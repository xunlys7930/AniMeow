use crate::{
    companion_ext::soft_delete_curator_item,
    repository::{
        query_curator_items, update_curator_cell_returning_watch_record, CellPatch, CuratorItem,
    },
    studio_features::{create_new_curator_item, NewCuratorItemInput},
    Result, StudioError,
};
use rusqlite::{Connection, TransactionBehavior};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "camelCase")]
pub enum Job {
    Add {
        input: NewCuratorItemInput,
        progress: i64,
    },
    Edit {
        before: CuratorItem,
        patch: CellPatch,
    },
    Remove {
        before: CuratorItem,
    },
}
#[derive(Serialize)]
pub struct Receipt {
    after: CuratorItem,
    undo: Option<CellPatch>,
}
fn stale() -> StudioError {
    StudioError::InvalidInput("作品、分类或收藏内容已变化，整批未写入，请刷新后重新预览".into())
}
fn entries(db: &Connection, local: &Connection) -> Result<HashMap<(String, i64), CuratorItem>> {
    Ok(query_curator_items(db, local)?
        .into_iter()
        .map(|it| ((it.kind.clone(), it.id), it))
        .collect())
}
fn inverse(item: &CuratorItem, patch: &CellPatch) -> Result<CellPatch> {
    if patch.id != item.id
        || patch.kind != item.kind
        || !matches!(item.kind.as_str(), "anime" | "book" | "live_action")
        || patch.record_watch_history
        || patch.title.is_some()
        || patch.original_title.is_some()
        || patch.synopsis.is_some()
        || patch.series_name.is_some()
        || patch.series_role.is_some()
        || patch.progress_total.is_some()
        || patch.book_chapters.is_some()
        || patch.book_volumes.is_some()
        || patch.media_format.is_some()
        || patch.raw_rating.is_some_and(|r| !(0..=100).contains(&r))
        || patch
            .memo
            .as_ref()
            .is_some_and(|s| s.chars().count() > 10000)
        || patch.progress_primary.is_some_and(|n| {
            n < 0 || item.kind == "book" || item.progress_total > 0 && n > item.progress_total
        })
    {
        return Err(stale());
    }
    let progress = patch.progress_primary.is_some();
    let status = progress || patch.status.is_some();
    Ok(CellPatch {
        kind: item.kind.clone(),
        id: item.id,
        progress_primary: progress.then_some(item.progress_primary),
        status: status.then(|| item.status.clone()),
        raw_rating: patch.raw_rating.map(|_| item.raw_rating.unwrap_or(0)),
        memo: patch
            .memo
            .as_ref()
            .map(|_| item.memo.clone().unwrap_or_default()),
        review: patch.review.as_ref().map(|_| item.review.clone()),
        tags: patch.tags.as_ref().map(|_| item.tags.clone()),
        cover_url: patch.cover_url.as_ref().map(|_| item.cover_url.clone()),
        release_date: patch
            .release_date
            .as_ref()
            .map(|_| item.release_date.clone()),
        studio_or_circle: patch
            .studio_or_circle
            .as_ref()
            .map(|_| item.studio_or_circle.clone()),
        watch_start_date: (status || patch.watch_start_date.is_some())
            .then(|| item.watch_start_date.clone().unwrap_or_default()),
        watch_finish_date: (status || patch.watch_finish_date.is_some())
            .then(|| item.watch_finish_date.clone().unwrap_or_default()),
        ..Default::default()
    })
}
pub fn apply(db: &mut Connection, local: &Connection, jobs: Vec<Job>) -> Result<Vec<Receipt>> {
    if jobs.is_empty() || jobs.len() > 5000 {
        return Err(stale());
    }
    let tx = db.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let mut current = entries(&tx, local)?;
    let mut sources: HashSet<_> = current
        .values()
        .filter_map(|it| Some((it.external_source.clone()?, it.external_id.clone()?)))
        .collect();
    let mut titles: HashSet<_> = current
        .values()
        .map(|it| (it.kind.clone(), it.title.trim().to_lowercase()))
        .collect();
    let mut result = vec![];
    for job in jobs {
        match job {
            Job::Add { input, progress } => {
                if let (Some(provider), Some(external)) =
                    (&input.external_source, &input.external_id)
                {
                    if !sources.insert((provider.clone(), external.clone())) {
                        return Err(stale());
                    }
                }
                if input.title.trim().is_empty() || input.title.chars().count() > 256 {
                    return Err(stale());
                }
                if !matches!(input.kind.as_str(), "anime" | "live_action" | "book")
                    || progress < 0
                    || progress > 100000
                    || input
                        .total_episodes
                        .is_some_and(|n| n < 0 || n > 100000 || n > 0 && n < progress)
                    || !titles.insert((input.kind.clone(), input.title.trim().to_lowercase()))
                {
                    return Err(stale());
                }
                let id = create_new_curator_item(&tx, &input)?;
                if progress > 0 || input.status.as_deref() == Some("看完") {
                    let patch = CellPatch {
                        id,
                        kind: input.kind.clone(),
                        progress_primary: Some(progress),
                        status: input.status.clone(),
                        watch_start_date: Some(String::new()),
                        watch_finish_date: Some(String::new()),
                        ..Default::default()
                    };
                    update_curator_cell_returning_watch_record(&tx, &patch)?;
                }
                result.push(((input.kind, id), None))
            }
            Job::Edit { before, patch } => {
                let key = (before.kind.clone(), before.id);
                let item = current.remove(&key).ok_or_else(stale)?;
                if serde_json::to_value(&item)? != serde_json::to_value(&before)? {
                    return Err(stale());
                }
                let undo = inverse(&item, &patch)?;
                if patch.raw_rating.is_some()
                    && tx
                        .query_row(
                            "SELECT COALESCE(ratingGrade,'') FROM animes WHERE id=?1",
                            [item.id],
                            |r| r.get::<_, String>(0),
                        )?
                        .trim()
                        != ""
                {
                    return Err(StudioError::InvalidInput(
                        "包含字母评分，已保护原评分，请单独修改".into(),
                    ));
                }
                update_curator_cell_returning_watch_record(&tx, &patch)?;
                result.push((key, Some(undo)))
            }
            Job::Remove { before } => {
                let item = current
                    .remove(&(before.kind.clone(), before.id))
                    .ok_or_else(stale)?;
                if !matches!(item.kind.as_str(), "anime" | "book" | "live_action")
                    || serde_json::to_value(&item)? != serde_json::to_value(&before)?
                {
                    return Err(stale());
                }
                soft_delete_curator_item(&tx, &before.kind, before.id)?;
            }
        }
    }
    let mut after = entries(&tx, local)?;
    let receipts = result
        .into_iter()
        .map(|(key, undo)| {
            Ok(Receipt {
                after: after.remove(&key).ok_or_else(stale)?,
                undo,
            })
        })
        .collect::<Result<Vec<_>>>()?;
    tx.commit()?;
    Ok(receipts)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn import_rejects_duplicates_and_modified_undo() {
        let dir = tempfile::tempdir().unwrap();
        let mut db = crate::schema::init_sync_db(&dir.path().join("test.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        let job = || {
            serde_json::from_value::<Job>(serde_json::json!({"op":"add","input":{"kind":"anime","title":"A","externalSource":"bilibili","externalId":"ss1","status":"在看","totalEpisodes":9},"progress":4})).unwrap()
        };
        assert!(apply(&mut db, &local, vec![job(), job()]).is_err());
        assert!(entries(&db, &local).unwrap().is_empty());
        let item = apply(&mut db, &local, vec![job()]).unwrap().remove(0).after;
        let mut duplicate = job();
        if let Job::Add { input, .. } = &mut duplicate {
            input.title = "别名".into();
        }
        assert!(apply(&mut db, &local, vec![duplicate]).is_err());
        assert_eq!(item.progress_primary, 4);
        let change = CellPatch {
            id: item.id,
            kind: item.kind.clone(),
            memo: Some("保留".into()),
            ..Default::default()
        };
        let edit = apply(
            &mut db,
            &local,
            vec![Job::Edit {
                before: item.clone(),
                patch: change,
            }],
        )
        .unwrap()
        .remove(0);
        assert!(apply(&mut db, &local, vec![Job::Remove { before: item }]).is_err());
        let restored = apply(
            &mut db,
            &local,
            vec![Job::Edit {
                before: edit.after,
                patch: edit.undo.unwrap(),
            }],
        )
        .unwrap()
        .remove(0);
        assert!(restored.after.memo.unwrap_or_default().is_empty());
    }
}
