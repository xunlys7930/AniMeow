use super::*;
use crate::repository::{
    query_curator_items, update_curator_cell_returning_watch_record, CellPatch, CuratorItem,
};
use crate::studio_features::create_new_curator_item;
use std::collections::HashSet;
fn stale() -> StudioError {
    StudioError::InvalidInput("书籍或游戏收藏发生变化，请重新核对".into())
}
fn carrier(kind: i64) -> Result<&'static str> {
    match kind {
        1 => Ok("book"),
        4 => Ok("game"),
        _ => Err(stale()),
    }
}
pub async fn read(dir: &Path, kind: i64, account: i64) -> Result<Vec<Value>> {
    carrier(kind)?;
    let mut all = vec![];
    let mut seen = HashSet::new();
    let mut expected = None;
    loop {
        let offset = all.len();
        let page=cloud_json_request(dir,Method::GET,&format!("api/auth/bangumi/relay/upload/collections?subject_type={kind}&offset={offset}&expected_bangumi_id={account}"),None,true,35).await?;
        let total = page["total"].as_u64().ok_or_else(stale)? as usize;
        let rows = page["data"].as_array().ok_or_else(stale)?;
        if page["offset"] != offset
            || total > 100000
            || expected.is_some_and(|n| n != total)
            || offset + rows.len() > total
            || offset < total && rows.is_empty()
        {
            return Err(stale());
        }
        expected = Some(total);
        for r in rows {
            let id = r["subject_id"]
                .as_i64()
                .filter(|n| *n > 0)
                .ok_or_else(stale)?;
            if !seen.insert(id)
                || bangumi_fields::fingerprint(r, kind)?.as_deref() != r["fingerprint"].as_str()
            {
                return Err(stale());
            }
            all.push(r.clone());
        }
        if all.len() == total {
            return Ok(all);
        }
    }
}
#[derive(Deserialize, Serialize)]
pub struct Choice {
    kind: i64,
    subject: i64,
    before: Option<CuratorItem>,
    remote: Option<Value>,
    fields: Vec<String>,
}
fn statuses(kind: i64) -> [&'static str; 5] {
    if kind == 4 {
        ["想玩", "已玩", "在玩", "搁置", "弃坑"]
    } else {
        ["未看", "看完", "在看", "搁置", "弃坑"]
    }
}
pub fn prepare(
    db: &mut Connection,
    local: &Connection,
    c: Choice,
    upload: bool,
    account: i64,
) -> Result<Option<Value>> {
    let kind = carrier(c.kind)?;
    let id = c.subject.to_string();
    if c.subject <= 0
        || c.fields.is_empty()
        || c.fields.iter().any(|s| {
            !matches!(
                s.as_str(),
                "type" | "rate" | "comment" | "volumes" | "chapters"
            )
        })
    {
        return Err(stale());
    }
    let tx = db.transaction()?;
    let items = query_curator_items(&tx, local)?;
    let mut matches = items.iter().filter(|it| {
        it.kind == kind
            && ((it.external_source.as_deref() == Some("bangumi")
                && it.external_id.as_deref() == Some(&id))
                || it.secondary_bangumi_id.as_deref() == Some(&id))
    });
    let current = matches.next();
    if matches.next().is_some()
        || serde_json::to_value(current)? != serde_json::to_value(&c.before)?
    {
        return Err(stale());
    }
    let r = c.remote.as_ref().unwrap_or(&Value::Null);
    if !r.is_null()
        && (r["subject_id"] != c.subject
            || bangumi_fields::fingerprint(r, c.kind)?.as_deref() != r["fingerprint"].as_str())
    {
        return Err(stale());
    }
    let has = |s: &str| c.fields.iter().any(|k| k == s);
    if (has("volumes") || has("chapters")) && kind != "book"
        || (current.is_none() || r.is_null()) && !has("type")
    {
        return Err(stale());
    }
    if let Some(it) = current {
        if kind == "book"
            && has("rate")
            && bangumi_fields::snapshot(&tx, it.id)?["grade"]
                .as_str()
                .is_some_and(|v| !v.is_empty())
        {
            return Err(StudioError::InvalidInput("请保留本机字母评分".into()));
        }
    }
    if upload {
        let it = current.ok_or_else(stale)?;
        let mut fields = json!({});
        if has("type") {
            let st = if it.status == "想看" {
                "未看"
            } else {
                it.status.as_str()
            };
            let index = statuses(c.kind)
                .iter()
                .position(|v| *v == st)
                .ok_or_else(|| StudioError::InvalidInput("自定义状态无法直接上报".into()))?;
            fields["type"] = json!(index + 1);
        }
        if has("rate") {
            let n = it.personal_score.unwrap_or_default();
            if n.fract() != 0.0 {
                return Err(StudioError::InvalidInput("小数评分无法无损上报".into()));
            }
            fields["rate"] = json!(n as i64);
        }
        if has("comment") {
            fields["comment"] = json!(it.review)
        }
        if has("volumes") {
            fields["volumes"] = json!(it.book_volumes.ok_or_else(stale)?)
        }
        if has("chapters") {
            fields["chapters"] = json!(it.book_chapters.ok_or_else(stale)?)
        }
        return Ok(Some(
            json!({"subject_type":c.kind,"subject_id":c.subject,"fields":fields,"private_new":true,
            "expected_fingerprint":r["fingerprint"],"expected_bangumi_id":account}),
        ));
    }
    let code = r["type"]
        .as_u64()
        .filter(|v| (1..=5).contains(v))
        .ok_or_else(stale)?;
    let status = statuses(c.kind)[code as usize - 1];
    let local_id = if let Some(it) = current {
        it.id
    } else {
        create_new_curator_item(
            &tx,
            &serde_json::from_value(
                json!({"kind":kind,"title":r["title"],"status":status,"externalSource":"bangumi","externalId":id}),
            )?,
        )?
    };
    let patch = CellPatch {
        id: local_id,
        kind: kind.into(),
        status: if has("type") {
            Some(status.to_string())
        } else {
            current.map(|it| it.status.clone())
        },
        raw_rating: if has("rate") {
            Some(r["rate"].as_i64().ok_or_else(stale)? * if kind == "game" { 1 } else { 10 })
        } else {
            None
        },
        review: if has("comment") {
            Some(r["comment"].as_str().ok_or_else(stale)?.into())
        } else {
            None
        },
        book_volumes: if has("volumes") {
            r["vol_status"].as_i64()
        } else {
            None
        },
        book_chapters: if has("chapters") {
            r["ep_status"].as_i64()
        } else {
            None
        },
        watch_start_date: if kind == "book" {
            Some(
                current
                    .and_then(|i| i.watch_start_date.clone())
                    .unwrap_or_default(),
            )
        } else {
            None
        },
        watch_finish_date: if kind == "book" {
            Some(
                current
                    .and_then(|i| i.watch_finish_date.clone())
                    .unwrap_or_default(),
            )
        } else {
            None
        },
        ..Default::default()
    };
    update_curator_cell_returning_watch_record(&tx, &patch)?;
    tx.commit()?;
    Ok(None)
}
pub async fn send(dir: &Path, body: Value) -> Result<()> {
    let fields = body["fields"].clone();
    bangumi_fields::send_fields(dir, body, fields).await
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn books_and_games_preserve_distinct_units() {
        let dir = tempfile::tempdir().unwrap();
        let mut db = crate::schema::init_sync_db(&dir.path().join("test.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        for kind in [1, 4] {
            let mut r = json!({"subject_id":kind*3,"subject_type":kind,"title":"测试","type":3,"rate":8,"ep_status":7,"vol_status":2,"comment":"短评","private":true,"tags":[]});
            r["fingerprint"] = json!(bangumi_fields::fingerprint(&r, kind).unwrap());
            let mut fields = vec!["type".to_string(), "rate".into(), "comment".into()];
            if kind == 1 {
                fields.extend(["volumes".into(), "chapters".into()]);
            }
            let mut choice = Choice {
                kind,
                subject: kind * 3,
                before: None,
                remote: Some(r),
                fields,
            };
            prepare(
                &mut db,
                &local,
                serde_json::from_value(serde_json::to_value(&choice).unwrap()).unwrap(),
                false,
                123,
            )
            .unwrap();
            let before = query_curator_items(&db, &local)
                .unwrap()
                .into_iter()
                .find(|it| it.kind == carrier(kind).unwrap())
                .unwrap();
            assert_eq!(before.review, "短评");
            assert_eq!(before.personal_score, Some(8.0));
            if kind == 1 {
                assert_eq!(before.book_chapters, Some(7));
                assert_eq!(before.book_volumes, Some(2))
            } else {
                assert_eq!(before.progress_primary, 0)
            }
            choice.before = Some(before);
            let body = prepare(&mut db, &local, choice, true, 123)
                .unwrap()
                .unwrap();
            assert_eq!(body["fields"]["rate"], 8);
            assert_eq!(body["fields"]["type"], 3);
        }
    }
}
