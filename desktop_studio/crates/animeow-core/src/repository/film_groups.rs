use regex::Regex;
use serde_json::Value;
use std::{collections::HashSet, sync::LazyLock};

// 与 Android FilmGroup 共用公开条目名单，构建时嵌入，离线可用。
static IDS: LazyLock<HashSet<&'static str>> = LazyLock::new(|| {
    include_str!("../../../../../android_app/app/src/main/res/raw/tokusatsu_bangumi_ids.txt")
        .lines().map(str::trim).filter(|id| !id.is_empty()).collect()
});
static TITLE: LazyLock<Regex> = LazyLock::new(|| Regex::new(concat!(
    r"(?i)奥特曼|奧特曼|超人力霸王|ウルトラマン|假面骑士|假面騎士|幪面超人|仮面ライダー|",
    r"超级战队|超級戰隊|スーパー戦隊|铠甲勇士|鎧甲勇士|金属英雄|牙狼[〈＜< ]?GARO|",
    r"哥斯拉|哥吉拉|ゴジラ|\b(Ultraman|Kamen Rider|Super Sentai|Power Rangers|Godzilla)\b"
)).expect("特摄片名规则无效"));

fn known_id(source: Option<&str>, id: Option<&str>) -> bool {
    source.is_some_and(|s| s.trim().eq_ignore_ascii_case("bangumi"))
        && id.is_some_and(|s| IDS.contains(s.trim()))
}

fn matches_reference(v: &Value) -> bool {
    let id = v["externalId"].as_u64().map(|n| n.to_string());
    known_id(v["source"].as_str(), v["externalId"].as_str().or(id.as_deref()))
        || ["title", "originalTitle"].iter().any(|key| v[*key].as_str().is_some_and(|s| TITLE.is_match(s)))
}

pub(super) fn classify(item: &super::CuratorItem, merged: &[Value]) -> Vec<String> {
    if item.kind != "live_action" {
        return Vec::new();
    }
    let mut series = false;
    let mut movie = false;
    let mut toku = false;
    for raw in item.media_format.iter().chain(&item.tags) {
        let label = raw.trim();
        match label.to_ascii_lowercase().as_str() {
            "电视剧" | "日剧" | "韩剧" | "美剧" | "英剧" | "欧美剧" | "华语剧" | "国产剧" | "港剧" | "台剧" | "tv" => series = true,
            "电影" | "剧场版" | "劇場版" | "映画" | "日影" | "movie" => movie = true,
            "特摄" | "特攝" | "特撮" | "真人特摄" | "特摄剧" | "特摄片" | "特撮ヒーロー" | "tokusatsu" => toku = true,
            _ => toku |= TITLE.find(label).is_some_and(|m| m.as_str() == label),
        }
    }
    let mut groups = Vec::new();
    if series { groups.push("series".into()); }
    if movie { groups.push("movie".into()); }
    if toku || known_id(item.external_source.as_deref(), item.external_id.as_deref())
        || TITLE.is_match(&item.title) || TITLE.is_match(&item.original_title)
        || merged.iter().any(matches_reference) {
        groups.push("tokusatsu".into());
    }
    groups
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn collection_groups_overlap_without_changing_tags() {
        use crate::schema::{init_local_db, init_sync_db};
        let path = std::path::Path::new(":memory:");
        let sync = init_sync_db(path).unwrap();
        let local = init_local_db(path).unwrap();
        sync.execute_batch(r#"INSERT INTO animes
            (id, title, subjectType, mediaFormat, mergedSourcesJson, externalSource, externalId)
            VALUES (1,'旧片','live_action','映画','[{"source":"bangumi","externalId":"1356"}]',NULL,NULL),
                   (2,'旧剧','live_action','日剧',NULL,'bangumi','6016'),
                   (3,'奥特曼','anime','TV',NULL,NULL,NULL),
                   (4,'假面骑士空我','live_action',NULL,NULL,NULL,NULL),
                   (5,'其他','live_action','MOVIE',NULL,'other','1356');"#).unwrap();
        let items = super::super::query_curator_items(&sync, &local).unwrap();
        let find = |id| items.iter().find(|it| it.id == id).unwrap();
        assert_eq!(find(1).film_groups, ["movie", "tokusatsu"]);
        assert_eq!(find(1).mobile_pass_through.merged_source_count, 1);
        assert_eq!(find(2).film_groups, ["series", "tokusatsu"]);
        assert!(find(3).film_groups.is_empty());
        assert_eq!(find(4).film_groups, ["tokusatsu"]);
        assert_eq!(find(5).film_groups, ["movie"]);
        assert!(items.iter().all(|it| it.tags.is_empty()));
        let mut item = find(5).clone();
        for alias in ["特撮", "特攝", "特摄", "Tokusatsu", "超级战队"] {
            item.tags = vec![alias.into()];
            assert_eq!(classify(&item, &[]), ["movie", "tokusatsu"]);
        }
    }

    #[test]
    fn old_import_references() {
        assert!(IDS.len() >= 1000);
        assert!(matches_reference(&json!({"source":"Bangumi","externalId":1356})));
        assert!(matches_reference(&json!({"source":"bangumi","externalId":" 1356 "})));
        assert!(!matches_reference(&json!({"source":"other","externalId":"1356"})));
        assert!(matches_reference(&json!({"originalTitle":"仮面ライダーW"})));
        assert!(matches_reference(&json!({"title":"Shin Godzilla"})));
        assert!(!matches_reference(&json!({"title":"Ultramansion"})));
    }
}
