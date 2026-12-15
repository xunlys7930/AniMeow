use super::*;
use sha2::{Digest, Sha256};

fn invalid(message: &str) -> StudioError {
    StudioError::InvalidInput(message.to_owned())
}

// Match the ordered JSON object signed by backend/utils/bangumiUpload.js.
#[derive(Serialize, Deserialize)]
struct Collection {
    subject_id: i64,
    subject_type: i64,
    r#type: i64,
    rate: i64,
    ep_status: i64,
    vol_status: i64,
    private: bool,
    comment: Option<String>,
    tags: Vec<String>,
}
pub(super) fn fingerprint(raw: &Value, kind: i64) -> Result<Option<String>> {
    let mut row: Collection =
        serde_json::from_value(raw.clone()).map_err(|_| invalid("收藏字段不全，请重新对比"))?;
    if row.subject_type != kind
        || !(1..=5).contains(&row.r#type)
        || !(0..=10).contains(&row.rate)
        || row.ep_status < 0
    {
        return Err(invalid("收藏字段异常，请重新对比"));
    }
    row.comment.get_or_insert_default();
    Ok(Some(hex::encode(Sha256::digest(
        serde_json::to_vec(&row).map_err(|_| invalid("无法核对收藏"))?,
    ))))
}

pub fn snapshot(db: &Connection, id: i64) -> Result<Value> {
    let mut value=db.query_row("SELECT status, watchedEpisodes, rating, ratingGrade, COALESCE(review,''),externalId,subjectType FROM animes WHERE id=?1 AND deletedAt IS NULL AND externalSource='bangumi'",[id],|r|{
        Ok(json!({"status":r.get::<_,String>(0)?,"progress":r.get::<_,i64>(1)?,"rating":r.get::<_,Option<i64>>(2)?,
          "grade":r.get::<_,Option<String>>(3)?,"comment":r.get::<_,String>(4)?,"external":r.get::<_,Option<String>>(5)?,"kind":r.get::<_,String>(6)?}))
    })?;
    let mut stmt=db.prepare("SELECT t.name FROM tags t JOIN anime_tags a ON t.id=a.tagId WHERE a.animeId=?1 ORDER BY t.name")?;
    let tags = stmt
        .query_map([id], |r| r.get::<_, String>(0))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    value["tags"] = json!(tags);
    Ok(value)
}
fn check(db: &Connection, row: &BangumiDiffRow) -> Result<i64> {
    let id = row
        .local_anime_id
        .ok_or_else(|| invalid("本机作品不存在"))?;
    let current = snapshot(db, id)?;
    if current != row.local_fields
        || current["external"] != row.subject_id.to_string()
        || !matches!(row.remote_subject_type, Some(2 | 6))
        || (current["kind"] == "live_action") != (row.remote_subject_type == Some(6))
    {
        return Err(invalid("本机内容或关联已变化，请重新对比"));
    }
    Ok(id)
}
pub(super) fn apply(db: &Connection, id: i64, row: &BangumiDiffRow) -> Result<()> {
    if check(db, row)? != id {
        return Err(invalid("关联已变化"));
    }
    let has = |s: &str| row.pull_fields.iter().any(|v| v == s);
    if has("tags") {
        if crate::repository::normalize_tag_list(&row.remote_tags) != row.remote_tags {
            return Err(invalid("标签无法无损保存，请先整理"));
        }
        db.execute("DELETE FROM anime_tags WHERE animeId=?1", [id])?;
        crate::repository::append_anime_tags(db, id, &row.remote_tags, true)?;
    }
    db.execute(
        "UPDATE animes SET status=CASE WHEN ?2 THEN ?3 ELSE status END,
        updatedAt=?4, statusChangedAt=CASE WHEN ?2 AND status<>?3 THEN ?4 ELSE statusChangedAt END,
        watchedEpisodes=CASE WHEN ?5 THEN ?6 ELSE watchedEpisodes END,
        rating=CASE WHEN ?7 THEN ?8 ELSE rating END,
        ratingGrade=CASE WHEN ?7 THEN ?9 ELSE ratingGrade END,
        review=CASE WHEN ?10 THEN ?11 ELSE review END WHERE id=?1",
        params![
            id,
            has("status"),
            row.remote_status,
            Utc::now().timestamp_millis(),
            has("progress"),
            row.remote_watched_eps,
            has("rating"),
            row.restore_rating
                .as_ref()
                .map(|v| v["rating"].as_i64())
                .unwrap_or(row.remote_rate_10.map(|n| n * 10)),
            row.restore_rating
                .as_ref()
                .and_then(|v| v["grade"].as_str()),
            has("comment"),
            row.remote_comment
        ],
    )?;
    Ok(())
}
pub fn selected(db: &Connection, row: &BangumiDiffRow, keys: &[String]) -> Result<Value> {
    check(db, row)?;
    let local = &row.local_fields;
    let mut fields = json!({});
    for k in keys {
        match k.as_str() {
            "status" => {
                let status = local["status"].as_str().unwrap_or("").trim();
                if !matches!(
                    status,
                    "未看" | "想看" | "在看" | "看完" | "搁置" | "弃坑" | "抛弃"
                ) {
                    return Err(invalid("自定义状态无法对应 Bangumi，请先调整状态"));
                }
                fields["type"] = json!(status_to_bgm_type(status))
            }
            "rating" => {
                let n = local["rating"].as_i64().unwrap_or(0);
                if n % 10 != 0 || local["grade"].as_str().is_some_and(|v| !v.is_empty()) {
                    return Err(invalid("字母或小数评分无法无损上传"));
                }
                fields["rate"] = json!(n / 10);
            }
            "progress" if row.remote_subject_type != Some(2) => {
                return Err(invalid("真人影视暂不上传集数"))
            }
            "tags" | "progress" | "comment" => fields[k.as_str()] = local[k.as_str()].clone(),
            _ => return Err(invalid("无法识别同步字段")),
        }
    }
    Ok(fields)
}
pub async fn upload(dir: &Path, row: &BangumiDiffRow, fields: Value, account: i64) -> Result<()> {
    if !matches!(row.remote_subject_type, Some(2 | 6))
        || !(row.diff_kind == "changed" && row.fingerprint.is_some()
            || row.diff_kind == "only_local"
                && row.fingerprint.is_none()
                && fields.get("type").is_some())
        || row.remote_subject_type == Some(6) && fields.get("progress").is_some()
    {
        return Err(invalid("作品类型、进度或对比结果无效，请重新对比"));
    }
    let body = json!({"subject_id":row.subject_id,"subject_type":row.remote_subject_type,"expected_bangumi_id":account,
        "expected_fingerprint":row.fingerprint,"fields":fields,"private_new":true});
    send_fields(dir, body, fields).await
}
pub(super) async fn send_fields(dir: &Path, mut body: Value, fields: Value) -> Result<()> {
    let subject_id = body["subject_id"].clone();
    let kind = body["subject_type"].clone();
    let prepared = cloud_json_request(
        dir,
        Method::POST,
        "api/auth/bangumi/relay/upload/prepare",
        Some(body.clone()),
        true,
        60,
    )
    .await?;
    body["expected_episode_fingerprint"] = prepared["episode_fingerprint"].clone();
    let result = cloud_json_request(
        dir,
        Method::POST,
        "api/auth/bangumi/relay/upload/apply",
        Some(body),
        true,
        60,
    )
    .await?;
    if result["verified"] != true
        || result["collection"]["subject_id"] != subject_id
        || result["collection"]["subject_type"] != kind
        || fields
            .as_object()
            .ok_or_else(|| invalid("请选择上报字段"))?
            .iter()
            .any(|(k, v)| {
                result["collection"][match k.as_str() {
                    "progress" | "chapters" => "ep_status",
                    "volumes" => "vol_status",
                    other => other,
                }] != *v
            })
    {
        return Err(invalid("上传结果待核实，请重新对比"));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn relay_fingerprint_matches_backend_with_unicode_and_missing_comment() {
        let row = json!({"subject_id":42,"subject_type":2,"type":3,"rate":7,"ep_status":8,
            "vol_status":0,"private":true,"tags":["标签"],"comment":null});
        assert_eq!(
            fingerprint(&row, 2).unwrap().as_deref(),
            Some("397ae2b8d20e5df7ce55d6c38a2bb83b680dc01810b0ff1b75c6da532831f6db")
        );
        assert!(fingerprint(&row, 6).is_err());
    }

    #[test]
    fn selective_merge_preserves_progress_rejects_stale_and_rolls_back() {
        let mut db = Connection::open_in_memory().unwrap();
        crate::schema::apply_sync_schema(&db).unwrap();
        db.execute("INSERT INTO animes(id,title,status,watchedEpisodes,totalEpisodes,externalSource,externalId,subjectType,review,rating,createdAt) VALUES(1,'A','在看',8,12,'bangumi','42','anime','旧',70,'now')",[]).unwrap();
        let mut row:BangumiDiffRow=serde_json::from_value(json!({
            "subjectId":42,"remoteSubjectType":2,"remoteTags":["收藏"],"localAnimeId":1,"title":"A",
            "diffKind":"changed","localSummary":"","remoteSummary":"","remoteStatus":"看完","remoteWatchedEps":0,
            "remoteTotalEps":0,"remoteRate10":9,"remoteCoverUrl":"","remoteAirDate":"","remoteComment":"新",
            "pullFields":["comment","tags"],"localFields":snapshot(&db,1).unwrap()
        })).unwrap();
        let mut invalid = row.clone();
        invalid.remote_tags = vec!["#".to_string()];
        assert!(bangumi_apply_pull_to_local(&mut db, &[row.clone(), invalid], true).is_err());
        assert_eq!(snapshot(&db, 1).unwrap()["comment"], "旧");
        assert_eq!(
            selected(&db, &row, &["comment".into()]).unwrap(),
            json!({"comment":"旧"})
        );
        bangumi_apply_pull_to_local(&mut db, &[row.clone()], true).unwrap();
        assert!(bangumi_apply_pull_to_local(&mut db, &[row.clone()], true).is_err());
        row.local_fields = snapshot(&db, 1).unwrap();
        assert_eq!(row.local_fields["comment"], "新");
        assert_eq!(row.local_fields["tags"], json!(["收藏"]));
        assert_eq!(row.local_fields["rating"], 70);
        row.pull_fields = vec!["rating".into(), "status".into()];
        bangumi_apply_pull_to_local(&mut db, &[row], true).unwrap();
        let after = snapshot(&db, 1).unwrap();
        assert_eq!(after["rating"], 90);
        assert_eq!(after["progress"], 8);
        assert_eq!(after["status"], "看完");
        let updated: i64 = db
            .query_row("SELECT updatedAt FROM animes WHERE id=1", [], |r| r.get(0))
            .unwrap();
        assert!(updated > 0);
        db.execute("UPDATE animes SET subjectType='live_action' WHERE id=1", [])
            .unwrap();
        let mut live: BangumiDiffRow = serde_json::from_value(json!({
            "subjectId":42,"remoteSubjectType":6,"remoteTags":[],"localAnimeId":1,"title":"A",
            "diffKind":"only_local","localSummary":"","remoteSummary":"","remoteStatus":"","remoteWatchedEps":0,
            "remoteTotalEps":0,"remoteRate10":null,"remoteCoverUrl":"","remoteAirDate":"","remoteComment":"",
            "pullFields":[],"localFields":snapshot(&db,1).unwrap()
        })).unwrap();
        assert_eq!(
            selected(&db, &live, &["rating".into()]).unwrap(),
            json!({"rate":9})
        );
        assert!(selected(&db, &live, &["progress".into()]).is_err());
        live.remote_subject_type = Some(2);
        assert!(selected(&db, &live, &["status".into()]).is_err());
    }
}
