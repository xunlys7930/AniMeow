pub(crate) mod tag_management;

use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WatchStatusItem {
    pub id: i64,
    pub name: String,
    pub color: i64,
    pub sort_order: i64,
    pub usage_count: i64,
}

/// 将颜色值规范为 32 位无符号不透明 ARGB（0xFFRRGGBB），兼容 Android Room 的有符号/无符号整型存储。
pub fn normalize_argb_color(raw: i64) -> i64 {
    let u = ((raw as u64 & 0xFFFF_FFFF) as u32) | 0xFF00_0000;
    i64::from(u)
}

/// 列出全部观看/阅读自定义状态，按 `sortOrder ASC, id ASC` 排序并附带在库作品使用计数（排除已软删条目）。
pub fn list_watch_statuses(sync_conn: &Connection) -> Result<Vec<WatchStatusItem>> {
    let mut stmt = sync_conn.prepare(
        "SELECT ws.id, ws.name, ws.color, ws.sortOrder,
                COUNT(CASE WHEN a.id IS NOT NULL AND a.deletedAt IS NULL THEN 1 END) AS usage_cnt
         FROM watch_statuses ws
         LEFT JOIN animes a ON a.status = ws.name
         GROUP BY ws.id, ws.name, ws.color, ws.sortOrder
         ORDER BY ws.sortOrder ASC, ws.id ASC",
    )?;
    let rows = stmt.query_map([], |r| {
        Ok(WatchStatusItem {
            id: r.get(0)?,
            name: r.get(1)?,
            color: normalize_argb_color(r.get(2)?),
            sort_order: r.get(3)?,
            usage_count: r.get(4)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

/// 新增或编辑自定义状态；编辑名称时在单库事务内联动更新 `animes.status`。
pub fn save_watch_status(
    sync_conn: &mut Connection,
    id: Option<i64>,
    name: &str,
    color: i64,
) -> Result<WatchStatusItem> {
    let clean_name = name.trim();
    if clean_name.is_empty() {
        return Err(StudioError::InvalidInput("状态名称不能为空".into()));
    }
    if clean_name.chars().count() > 24 {
        return Err(StudioError::InvalidInput("状态名称不能超过 24 个字符".into()));
    }
    let norm_color = normalize_argb_color(color);

    let target_id = match id {
        None => {
            let dup: Option<i64> = sync_conn
                .query_row(
                    "SELECT id FROM watch_statuses WHERE LOWER(name) = LOWER(?1) LIMIT 1",
                    params![clean_name],
                    |r| r.get(0),
                )
                .optional()?;
            if dup.is_some() {
                return Err(StudioError::InvalidInput(format!(
                    "状态「{clean_name}」已存在"
                )));
            }
            let next_order: i64 = sync_conn.query_row(
                "SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM watch_statuses",
                [],
                |r| r.get(0),
            )?;
            sync_conn.execute(
                "INSERT INTO watch_statuses (name, color, sortOrder) VALUES (?1, ?2, ?3)",
                params![clean_name, norm_color, next_order],
            )?;
            sync_conn.last_insert_rowid()
        }
        Some(edit_id) => {
            let tx = sync_conn.savepoint()?;
            let old_name: Option<String> = tx
                .query_row(
                    "SELECT name FROM watch_statuses WHERE id = ?1",
                    params![edit_id],
                    |r| r.get(0),
                )
                .optional()?;
            let Some(old_name) = old_name else {
                return Err(StudioError::InvalidInput("要编辑的状态不存在".into()));
            };
            let conflict: Option<i64> = tx
                .query_row(
                    "SELECT id FROM watch_statuses WHERE LOWER(name) = LOWER(?1) AND id != ?2 LIMIT 1",
                    params![clean_name, edit_id],
                    |r| r.get(0),
                )
                .optional()?;
            if conflict.is_some() {
                return Err(StudioError::InvalidInput(format!(
                    "状态「{clean_name}」已存在"
                )));
            }
            tx.execute(
                "UPDATE watch_statuses SET name = ?1, color = ?2 WHERE id = ?3",
                params![clean_name, norm_color, edit_id],
            )?;
            if old_name != clean_name {
                let now_ms = Utc::now().timestamp_millis();
                tx.execute(
                    "UPDATE animes SET status = ?1, updatedAt = ?2 WHERE status = ?3",
                    params![clean_name, now_ms, old_name],
                )?;
            }
            tx.commit()?;
            edit_id
        }
    };

    sync_conn
        .query_row(
            "SELECT ws.id, ws.name, ws.color, ws.sortOrder,
                    COUNT(CASE WHEN a.id IS NOT NULL AND a.deletedAt IS NULL THEN 1 END)
             FROM watch_statuses ws
             LEFT JOIN animes a ON a.status = ws.name
             WHERE ws.id = ?1
             GROUP BY ws.id, ws.name, ws.color, ws.sortOrder",
            params![target_id],
            |r| {
                Ok(WatchStatusItem {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    color: normalize_argb_color(r.get(2)?),
                    sort_order: r.get(3)?,
                    usage_count: r.get(4)?,
                })
            },
        )
        .map_err(Into::into)
}

/// 删除自定义状态；若仍有作品使用该状态（含回收站），必须在事务内迁移到指定替代状态后删除。
pub fn delete_watch_status(
    sync_conn: &mut Connection,
    id: i64,
    replacement_status_id: Option<i64>,
) -> Result<usize> {
    let tx = sync_conn.savepoint()?;
    let total_count: i64 = tx.query_row("SELECT COUNT(*) FROM watch_statuses", [], |r| r.get(0))?;
    if total_count <= 1 {
        return Err(StudioError::InvalidInput("至少需要保留 1 个状态".into()));
    }

    let target_name: Option<String> = tx
        .query_row(
            "SELECT name FROM watch_statuses WHERE id = ?1",
            params![id],
            |r| r.get(0),
        )
        .optional()?;
    let Some(target_name) = target_name else {
        return Err(StudioError::InvalidInput("要删除的状态不存在".into()));
    };

    let ref_count: i64 = tx.query_row(
        "SELECT COUNT(*) FROM animes WHERE status = ?1",
        params![target_name],
        |r| r.get(0),
    )?;

    let mut migrated = 0usize;
    if ref_count > 0 {
        let rep_id = replacement_status_id.ok_or_else(|| {
            StudioError::InvalidInput("仍有作品使用该状态，请先选择迁移的目标状态".into())
        })?;
        if rep_id == id {
            return Err(StudioError::InvalidInput("迁移的目标状态不能是当前要删除的状态".into()));
        }
        let rep_name: Option<String> = tx
            .query_row(
                "SELECT name FROM watch_statuses WHERE id = ?1",
                params![rep_id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(rep_name) = rep_name else {
            return Err(StudioError::InvalidInput("所选迁移目标状态不存在".into()));
        };
        let now_ms = Utc::now().timestamp_millis();
        migrated = tx.execute(
            "UPDATE animes SET status = ?1, statusChangedAt = ?2, updatedAt = ?2 WHERE status = ?3",
            params![rep_name, now_ms, target_name],
        )?;
    }

    tx.execute("DELETE FROM watch_statuses WHERE id = ?1", params![id])?;
    tx.commit()?;
    Ok(migrated)
}

/// 按传入顺序重排 `watch_statuses.sortOrder`（0-based）；未列出的项顺延在后。
pub fn reorder_watch_statuses(sync_conn: &mut Connection, ordered_ids: &[i64]) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    let mut all_ids = Vec::new();
    {
        let mut stmt = tx.prepare("SELECT id FROM watch_statuses ORDER BY sortOrder ASC, id ASC")?;
        let rows = stmt.query_map([], |r| r.get::<_, i64>(0))?;
        for r in rows {
            all_ids.push(r?);
        }
    }
    let existing_set: HashSet<i64> = all_ids.iter().copied().collect();
    let mut final_order = Vec::with_capacity(all_ids.len());
    let mut seen = HashSet::new();
    for &id in ordered_ids {
        if existing_set.contains(&id) && seen.insert(id) {
            final_order.push(id);
        }
    }
    for id in all_ids {
        if seen.insert(id) {
            final_order.push(id);
        }
    }
    for (idx, id) in final_order.into_iter().enumerate() {
        tx.execute(
            "UPDATE watch_statuses SET sortOrder = ?1 WHERE id = ?2",
            params![idx as i64, id],
        )?;
    }
    tx.commit()?;
    Ok(())
}

/// 设置或清除标签颜色（`None` 恢复默认配色）。
pub fn update_tag_color(sync_conn: &Connection, tag_id: i64, color: Option<i64>) -> Result<()> {
    let exists: Option<i64> = sync_conn
        .query_row("SELECT id FROM tags WHERE id = ?1", params![tag_id], |r| r.get(0))
        .optional()?;
    if exists.is_none() {
        return Err(StudioError::InvalidInput("标签不存在".into()));
    }
    let norm = color.map(normalize_argb_color);
    sync_conn.execute(
        "UPDATE tags SET color = ?1 WHERE id = ?2",
        params![norm, tag_id],
    )?;
    Ok(())
}

/// 批量写入标签自定义顺序（0-based）；传入空切片则清除自定义排序，恢复默认排序。
pub fn reorder_tags(sync_conn: &mut Connection, ordered_ids: &[i64]) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    if ordered_ids.is_empty() {
        tx.execute("UPDATE tags SET sortOrder = NULL", [])?;
        tx.commit()?;
        return Ok(());
    }
    let mut seen = HashSet::new();
    let mut idx = 0i64;
    for &id in ordered_ids {
        if seen.insert(id) {
            let changed = tx.execute(
                "UPDATE tags SET sortOrder = ?1 WHERE id = ?2",
                params![idx, id],
            )?;
            if changed > 0 {
                idx += 1;
            }
        }
    }
    tx.commit()?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::backup::{export_native_backup, restore_native_backup, BackupPaths, RestoreSelection, RestoreStrategy};
    use crate::schema::init_sync_db;

    #[test]
    fn list_and_save_watch_status_renames_and_counts_active_works() {
        let dir = tempfile::tempdir().unwrap();
        let mut conn = init_sync_db(&dir.path().join("animeow.db")).unwrap();

        let initial = list_watch_statuses(&conn).unwrap();
        assert_eq!(
            initial.iter().map(|s| s.name.as_str()).collect::<Vec<_>>(),
            vec!["在看", "看完", "想看", "弃坑"]
        );

        let created = save_watch_status(&mut conn, None, "二刷", 0x7F336699).unwrap();
        assert_eq!(created.name, "二刷");
        assert_eq!(created.color, i64::from(0xFF336699_u32));
        assert_eq!(created.sort_order, 4);

        // 大小写或重复拦截
        let dup_err = save_watch_status(&mut conn, None, "二刷", 0xFF112233);
        assert!(dup_err.is_err());

        conn.execute(
            "INSERT INTO animes (title, status) VALUES ('作品A', '二刷'), ('作品B', '二刷')",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO animes (title, status, deletedAt) VALUES ('软删作品', '二刷', '2026-11-26T00:00:00Z')",
            [],
        )
        .unwrap();

        let before_rename = list_watch_statuses(&conn).unwrap();
        let custom_item = before_rename.iter().find(|s| s.id == created.id).unwrap();
        assert_eq!(custom_item.usage_count, 2);

        let renamed = save_watch_status(&mut conn, Some(created.id), "反复重温", 0xFFAA4422).unwrap();
        assert_eq!(renamed.name, "反复重温");
        assert_eq!(renamed.usage_count, 2);

        let migrated_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM animes WHERE status = '反复重温'",
                [],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(migrated_count, 3);
    }

    #[test]
    fn delete_watch_status_enforces_replacement_and_last_status_guard() {
        let dir = tempfile::tempdir().unwrap();
        let mut conn = init_sync_db(&dir.path().join("animeow.db")).unwrap();

        let custom = save_watch_status(&mut conn, None, "收藏", 0xFF2288AA).unwrap();
        conn.execute("INSERT INTO animes (title, status) VALUES ('作品1', '收藏')", [])
            .unwrap();

        // 有引用未传替代状态应报错并回滚
        assert!(delete_watch_status(&mut conn, custom.id, None).is_err());
        assert_eq!(
            list_watch_statuses(&conn)
                .unwrap()
                .iter()
                .filter(|s| s.id == custom.id)
                .count(),
            1
        );

        let watching_id = list_watch_statuses(&conn)
            .unwrap()
            .into_iter()
            .find(|s| s.name == "在看")
            .unwrap()
            .id;
        let migrated = delete_watch_status(&mut conn, custom.id, Some(watching_id)).unwrap();
        assert_eq!(migrated, 1);

        let status_after: String = conn
            .query_row("SELECT status FROM animes WHERE title = '作品1'", [], |r| r.get(0))
            .unwrap();
        assert_eq!(status_after, "在看");

        // 删到只剩 1 个时应拦截
        let rest = list_watch_statuses(&conn).unwrap();
        for s in rest.iter().skip(1) {
            delete_watch_status(&mut conn, s.id, None).unwrap();
        }
        let last_id = list_watch_statuses(&conn).unwrap()[0].id;
        assert!(delete_watch_status(&mut conn, last_id, None).is_err());
    }

    #[test]
    fn reorder_statuses_and_tags_color_sort_roundtrip_backup() {
        let dir = tempfile::tempdir().unwrap();
        let mut conn = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let paths = BackupPaths::from_studio_root(dir.path());

        let s_custom = save_watch_status(&mut conn, None, "神作", 0xFF9933CC).unwrap();
        let all = list_watch_statuses(&conn).unwrap();
        let mut ids: Vec<i64> = all.iter().map(|s| s.id).collect();
        ids.reverse();
        reorder_watch_statuses(&mut conn, &ids).unwrap();
        let reordered = list_watch_statuses(&conn).unwrap();
        assert_eq!(reordered[0].id, s_custom.id);
        assert_eq!(reordered[0].sort_order, 0);

        conn.execute("INSERT INTO tags (id, name, blocked) VALUES (1, '日常', 0), (2, '治愈', 0)", [])
            .unwrap();
        update_tag_color(&conn, 2, Some(0xFF44AA88)).unwrap();
        reorder_tags(&mut conn, &[2, 1]).unwrap();

        let zip_path = dir.path().join("backup.animeow.zip");
        export_native_backup(&conn, &zip_path, &paths, false, false).unwrap();

        // 恢复到新库验证保真
        let mut conn2 = init_sync_db(&dir.path().join("animeow2.db")).unwrap();
        restore_native_backup(
            &mut conn2,
            &zip_path,
            &paths,
            RestoreSelection::default(),
            RestoreStrategy::Replace,
        )
        .unwrap();

        let restored_statuses = list_watch_statuses(&conn2).unwrap();
        assert_eq!(restored_statuses[0].name, "神作");
        assert_eq!(restored_statuses[0].color, i64::from(0xFF9933CC_u32));

        let (tag_color, tag_order): (Option<i64>, Option<i64>) = conn2
            .query_row("SELECT color, sortOrder FROM tags WHERE name = '治愈'", [], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })
            .unwrap();
        assert_eq!(tag_color, Some(i64::from(0xFF44AA88_u32)));
        assert_eq!(tag_order, Some(0));

        // 空数组清除自定义排序
        reorder_tags(&mut conn2, &[]).unwrap();
        let cleared_order: Option<i64> = conn2
            .query_row("SELECT sortOrder FROM tags WHERE name = '治愈'", [], |r| r.get(0))
            .unwrap();
        assert_eq!(cleared_order, None);
    }
}
