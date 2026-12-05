use super::is_blank_or_null_field;
use crate::repository::query_curator_items;
use crate::Result;
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::HashSet;
use std::path::Path;

pub struct CoverProjection {
    pub cover_obj: Value,
    pub cover_type: &'static str,   // "local" | "remote" | "none"
    pub cover_source: &'static str, // "user_custom" | "external_remote" | "external_native" | "none"
    pub cover_url: Option<String>,
    pub cover_local_path: Option<String>,
    /// 本地文件按磁盘存在性返回 Some(true/false)；远程 URL 严格反映缓存探测结果，未探测时返回 None（JSON null），禁止把未探测 URL 假标 true。
    pub cover_available: Option<bool>,
    pub cover_updated_at: Option<String>,
    pub missing_cover: bool,
}

/// 判定本地 `animeow-cover://` 文件是否属于程序回填/入库自动落盘（external_native），其余均保守视为用户自定义（user_custom）。
pub fn is_auto_native_cover_rel(rel: &str, field_source_cover: Option<&str>) -> bool {
    let fname = rel.rsplit('/').next().unwrap_or(rel);
    if fname.starts_with("rehydrate_") || fname.starts_with("create_") {
        return true;
    }
    matches!(field_source_cover, Some("external"))
}

/// 统一投影作品封面信息，保证 `cover.source`（`user_custom` | `external_remote` | `external_native` | `none`）与 `fieldSources.cover` 单一事实来源一致。
pub fn inspect_cover_metadata_with_source(
    raw_cover: &str,
    field_source_cover: Option<&str>,
    studio_data_dir: Option<&Path>,
    local_conn: Option<&Connection>,
) -> CoverProjection {
    let trimmed = raw_cover.trim();
    if is_blank_or_null_field(trimmed) {
        return CoverProjection {
            cover_obj: json!({
                "type": "none",
                "coverType": "none",
                "source": "none",
                "url": Value::Null,
                "localPath": Value::Null,
                "available": false,
            }),
            cover_type: "none",
            cover_source: "none",
            cover_url: None,
            cover_local_path: None,
            cover_available: Some(false),
            cover_updated_at: None,
            missing_cover: true,
        };
    }
    if trimmed.starts_with("animeow-cover://") {
        let rel = trimmed.trim_start_matches("animeow-cover://");
        let source = if is_auto_native_cover_rel(rel, field_source_cover) {
            "external_native"
        } else {
            "user_custom"
        };
        let (resolved_path, available, updated_at) = if let Some(dir) = studio_data_dir {
            let covers_root = dir.join("covers");
            if let Some((_, abs_path)) = crate::backup::resolve_existing_cover_file(&covers_root, rel) {
                let mtime = std::fs::metadata(&abs_path)
                    .ok()
                    .and_then(|m| m.modified().ok())
                    .map(|t| chrono::DateTime::<chrono::Utc>::from(t).to_rfc3339());
                (Some(abs_path.to_string_lossy().to_string()), true, mtime)
            } else {
                (Some(covers_root.join(rel).to_string_lossy().to_string()), false, None)
            }
        } else {
            (Some(rel.to_string()), true, None)
        };
        return CoverProjection {
            cover_obj: json!({
                "type": "local_native",
                "coverType": "local",
                "source": source,
                "url": trimmed,
                "localPath": resolved_path,
                "available": available,
            }),
            cover_type: "local",
            cover_source: source,
            cover_url: Some(trimmed.to_string()),
            cover_local_path: resolved_path,
            cover_available: Some(available),
            cover_updated_at: updated_at,
            missing_cover: !available,
        };
    }
    if trimmed.starts_with("file://")
        || trimmed.starts_with('/')
        || trimmed.get(1..3).is_some_and(|s| s == ":\\" || s == ":/")
    {
        let local_path = trimmed.trim_start_matches("file:///").trim_start_matches("file://");
        let path_obj = std::path::Path::new(local_path);
        let exists = path_obj.exists();
        let mtime = if exists {
            std::fs::metadata(path_obj)
                .ok()
                .and_then(|m| m.modified().ok())
                .map(|t| chrono::DateTime::<chrono::Utc>::from(t).to_rfc3339())
        } else {
            None
        };
        return CoverProjection {
            cover_obj: json!({
                "type": "local_file",
                "coverType": "local",
                "source": "user_custom",
                "url": trimmed,
                "localPath": local_path,
                "available": exists,
            }),
            cover_type: "local",
            cover_source: "user_custom",
            cover_url: Some(trimmed.to_string()),
            cover_local_path: Some(local_path.to_string()),
            cover_available: Some(exists),
            cover_updated_at: mtime,
            missing_cover: !exists,
        };
    }
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        let host_kind = if trimmed.contains("bgm.tv")
            || trimmed.contains("lain.bgm.tv")
            || trimmed.contains("img-bgm.xunlys.top")
            || trimmed.contains("/api/catalog/public/image")
        {
            "bangumi"
        } else if trimmed.contains("vndb") {
            "vndb"
        } else if trimmed.contains("dlsite") {
            "dlsite"
        } else {
            "other"
        };
        let cached = local_conn.and_then(|c| crate::agent::storage::get_cached_cover_probe(c, trimmed));
        let (avail_opt, checked_at) = match cached {
            Some((ok, ts)) => (Some(ok), Some(ts)),
            None => (None, None),
        };
        return CoverProjection {
            cover_obj: json!({
                "type": "remote_url",
                "coverType": "remote",
                "source": "external_remote",
                "provider": host_kind,
                "url": trimmed,
                "localPath": Value::Null,
                "available": avail_opt,
            }),
            cover_type: "remote",
            cover_source: "external_remote",
            cover_url: Some(trimmed.to_string()),
            cover_local_path: None,
            cover_available: avail_opt,
            cover_updated_at: checked_at,
            missing_cover: avail_opt == Some(false),
        };
    }
    CoverProjection {
        cover_obj: json!({
            "type": "unknown",
            "coverType": "none",
            "source": "none",
            "url": trimmed,
            "localPath": Value::Null,
            "available": false,
        }),
        cover_type: "none",
        cover_source: "none",
        cover_url: None,
        cover_local_path: None,
        cover_available: Some(false),
        cover_updated_at: None,
        missing_cover: true,
    }
}

/// D3/D5：兼容旧调用签名（无 `fieldSources` 提示时按文件名规则识别）
pub fn inspect_cover_metadata_detailed(
    raw_cover: &str,
    studio_data_dir: Option<&Path>,
    local_conn: Option<&Connection>,
) -> CoverProjection {
    inspect_cover_metadata_with_source(raw_cover, None, studio_data_dir, local_conn)
}

/// D3：兼容旧调用签名
pub fn inspect_cover_metadata(raw_cover: &str) -> (Value, bool) {
    let p = inspect_cover_metadata_detailed(raw_cover, None, None);
    (p.cover_obj, p.missing_cover)
}

/// 收集所有被在库作品、回收站软删除作品、角色以及未撤销/待确认提案快照引用的 `covers/native/` 文件名，
/// 确保孤儿清理绝不误删任何仍在引用或尚可撤销的本地封面。
pub fn collect_protected_native_cover_filenames(
    sync_conn: &Connection,
    local_conn: &Connection,
) -> HashSet<String> {
    let (protected, scan_result) = scan_protected_native_cover_filenames(sync_conn, local_conn);
    if let Err(error) = scan_result {
        eprintln!("[cover] 封面引用扫描不完整：{error}");
    }
    protected
}

fn scan_protected_native_cover_filenames(
    sync_conn: &Connection,
    local_conn: &Connection,
) -> (HashSet<String>, Result<()>) {
    let mut protected = HashSet::new();
    let result = (|| {
        let mut collect_from_text = |text: &str| {
            let mut cursor = text;
            while let Some(pos) = cursor.find("animeow-cover://") {
                let after = &cursor[pos + "animeow-cover://".len()..];
                let end = after
                    .find(|c: char| matches!(c, '"' | '\'' | '\\' | ' ' | '\n' | '\r' | '\t' | ',' | ')' | '}'))
                    .unwrap_or(after.len());
                let rel = after[..end].trim().trim_start_matches('/');
                if let Some(fname) = rel.strip_prefix("native/") {
                    if !fname.is_empty() && !fname.contains('/') && !fname.contains("..") {
                        protected.insert(fname.to_string());
                    }
                }
                cursor = &after[end..];
            }
        };

        for sql in [
            "SELECT COALESCE(coverUrl, '') FROM animes WHERE coverUrl IS NOT NULL",
            "SELECT COALESCE(coverUrl, '') FROM games WHERE coverUrl IS NOT NULL",
            "SELECT COALESCE(coverUrl, '') FROM audio_works WHERE coverUrl IS NOT NULL",
            "SELECT COALESCE(imageUrl, '') FROM characters WHERE imageUrl IS NOT NULL",
        ] {
            let mut stmt = sync_conn.prepare(sql)?;
            let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
            for row in rows {
                collect_from_text(&row?);
            }
        }
        // 保护还在等待确认或仍可撤销的提案引用。
        let mut stmt = local_conn.prepare(
            "SELECT COALESCE(ops_json, ''), COALESCE(rollback_snapshot_json, '')
             FROM agent_proposals
             WHERE status IN (?1, ?2, ?3)",
        )?;
        let rows = stmt.query_map(
            rusqlite::params![
                crate::agent::types::ProposalStatus::Pending.as_str(),
                crate::agent::types::ProposalStatus::Applied.as_str(),
                crate::agent::types::ProposalStatus::AutoApplied.as_str(),
            ],
            |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)),
        )?;
        for row in rows {
            let (ops, snapshot) = row?;
            collect_from_text(&ops);
            collect_from_text(&snapshot);
        }
        Ok(())
    })();
    (protected, result)
}

/// 实测统计全库 `coverType` / `cover.source` 分布以及 `covers/native/` 目录真实磁盘占用与孤儿文件数。
pub fn compute_cover_baseline_stats(
    sync_conn: &Connection,
    local_conn: &Connection,
    studio_data_dir: &Path,
) -> Result<crate::agent::types::CoverBaselineStats> {
    let items = query_curator_items(sync_conn, local_conn)?;
    let mut remote_count = 0usize;
    let mut local_user_custom_count = 0usize;
    let mut local_external_native_count = 0usize;
    let mut none_count = 0usize;

    for it in &items {
        let fsrc = crate::agent::storage::load_work_field_sources(local_conn, &it.kind, it.id)
            .ok()
            .and_then(|m| m.get("cover").map(|(s, _)| s.clone()));
        let cov = inspect_cover_metadata_with_source(
            &it.cover_url,
            fsrc.as_deref(),
            Some(studio_data_dir),
            Some(local_conn),
        );
        match cov.cover_source {
            "external_remote" => remote_count += 1,
            "user_custom" => local_user_custom_count += 1,
            "external_native" => local_external_native_count += 1,
            _ => none_count += 1,
        }
    }

    let (protected, scan_result) = scan_protected_native_cover_filenames(sync_conn, local_conn);
    scan_result?;
    let native_dir = studio_data_dir.join("covers").join("native");
    let mut native_dir_file_count = 0usize;
    let mut native_dir_total_bytes = 0u64;
    let mut rehydrate_file_count = 0usize;
    let mut rehydrate_total_bytes = 0u64;
    let mut orphan_file_count = 0usize;
    let mut orphan_total_bytes = 0u64;

    if let Ok(entries) = std::fs::read_dir(&native_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let Some(fname) = path.file_name().and_then(|s| s.to_str()) else {
                continue;
            };
            if fname.ends_with(".tmp") {
                continue;
            }
            let bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
            native_dir_file_count += 1;
            native_dir_total_bytes += bytes;
            if fname.starts_with("rehydrate_") || fname.starts_with("create_") {
                rehydrate_file_count += 1;
                rehydrate_total_bytes += bytes;
            }
            if !protected.contains(fname) {
                orphan_file_count += 1;
                orphan_total_bytes += bytes;
            }
        }
    }

    let rehydrate_avg_bytes = if rehydrate_file_count > 0 {
        rehydrate_total_bytes / (rehydrate_file_count as u64)
    } else {
        0
    };

    Ok(crate::agent::types::CoverBaselineStats {
        total_works: items.len(),
        remote_count,
        local_user_custom_count,
        local_external_native_count,
        none_count,
        native_dir_file_count,
        native_dir_total_bytes,
        rehydrate_file_count,
        rehydrate_total_bytes,
        rehydrate_avg_bytes,
        orphan_file_count,
        orphan_total_bytes,
    })
}

/// 扫描或清理 `covers/native/` 下不再被任何作品、回收站记录、角色或可撤销提案引用的孤儿封面文件。
/// `dry_run = true` 时只扫描汇报、不删除文件；`dry_run = false` 时执行物理清理并汇报释放字节数。
pub fn cleanup_orphan_native_covers(
    sync_conn: &Connection,
    local_conn: &Connection,
    studio_data_dir: &Path,
    dry_run: bool,
) -> Result<crate::agent::types::OrphanCoverCleanupResult> {
    let (protected, scan_result) = scan_protected_native_cover_filenames(sync_conn, local_conn);
    scan_result?;
    let native_dir = studio_data_dir.join("covers").join("native");
    let mut scanned_files = 0usize;
    let mut protected_files = 0usize;
    let mut orphan_files = Vec::<String>::new();
    let mut removed_count = 0usize;
    let mut freed_bytes = 0u64;

    if let Ok(entries) = std::fs::read_dir(&native_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let Some(fname) = path.file_name().and_then(|s| s.to_str()) else {
                continue;
            };
            if fname.ends_with(".tmp") {
                continue;
            }
            scanned_files += 1;
            if protected.contains(fname) {
                protected_files += 1;
                continue;
            }
            let bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
            orphan_files.push(fname.to_string());
            if !dry_run {
                if std::fs::remove_file(&path).is_ok() {
                    removed_count += 1;
                    freed_bytes += bytes;
                }
            } else {
                freed_bytes += bytes;
            }
        }
    }
    orphan_files.sort();
    let message = if dry_run {
        if orphan_files.is_empty() {
            format!("扫描完成：covers/native/ 共 {scanned_files} 个文件，均处于引用或可撤销保护中，无孤儿文件。")
        } else {
            format!(
                "扫描发现 {} 个无引用孤儿封面文件（预计可释放 {} 字节）；请经用户二次确认后再执行清理。",
                orphan_files.len(),
                freed_bytes
            )
        }
    } else if removed_count == 0 {
        "未发现可清理的孤儿封面文件。".into()
    } else {
        format!("已安全清理 {removed_count} 个孤儿本地封面文件，释放 {freed_bytes} 字节。")
    };
    Ok(crate::agent::types::OrphanCoverCleanupResult {
        dry_run,
        scanned_files,
        protected_files,
        orphan_files,
        removed_count,
        freed_bytes,
        message,
    })
}
