use crate::{Result, StudioError};
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Serialize, Deserialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Action {
    Start,
    Manual,
    Playback,
    Undo,
    Pause,
    Resume,
    End,
    Cancel,
}
#[derive(Serialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Round {
    number: i64,
    round_id: String,
    last_id: String,
    sequence: i64,
    total: i64,
    dates: Vec<String>,
    state: State,
}
#[derive(Serialize, Debug, Clone, Copy, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum State {
    Active,
    Paused,
    Completed,
    Ended,
    Cancelled,
}
fn invalid() -> StudioError {
    StudioError::InvalidInput("重看进度或轮次已变化，请刷新后再操作".into())
}
impl Round {
    fn accepts(&self, a: Action) -> bool {
        use State::*;
        let open = matches!(self.state, Active | Paused);
        match a {
            Action::Start => !open,
            Action::Manual | Action::Playback | Action::Pause => self.state == Active,
            Action::Resume => self.state == Paused,
            Action::End => open && !self.dates.is_empty(),
            Action::Cancel => open && self.dates.is_empty(),
            Action::Undo => !self.dates.is_empty() && matches!(self.state, Active | Completed),
        }
    }
}
pub fn list(db: &Connection, anime_id: i64) -> Result<Vec<Round>> {
    let mut stmt=db.prepare("SELECT id,sequence,roundId,action,episode,total,recordedAt FROM rewatch_events WHERE animeId=?1 ORDER BY sequence")?;
    let mut rows = stmt.query([anime_id])?;
    let mut result: Vec<Round> = vec![];
    while let Some(row) = rows.next()? {
        let id: String = row.get(0)?;
        let sequence: i64 = row.get(1)?;
        let round_id: String = row.get(2)?;
        let action: Action = serde_json::from_value(serde_json::Value::String(row.get(3)?))
            .map_err(|_| invalid())?;
        let episode: i64 = row.get(4)?;
        let total: i64 = row.get(5)?;
        if total < 1
            || sequence != result.last().map_or(1, |r| r.sequence + 1)
            || result.last().is_some_and(|r| !r.accepts(action))
        {
            return Err(invalid());
        }
        if action == Action::Start {
            if round_id != id || episode != 0 {
                return Err(invalid());
            }
            let number = result
                .last()
                .map_or(2, |r| r.number + i64::from(r.state != State::Cancelled));
            result.push(Round {
                number,
                round_id,
                last_id: id,
                sequence,
                total,
                dates: vec![],
                state: State::Active,
            });
            continue;
        }
        let r = result.last_mut().ok_or_else(invalid)?;
        if r.round_id != round_id
            || r.total != total
            || episode
                != r.dates.len() as i64
                    + i64::from(matches!(action, Action::Manual | Action::Playback))
        {
            return Err(invalid());
        }
        r.last_id = id;
        r.sequence = sequence;
        r.state = match action {
            Action::Manual | Action::Playback => {
                r.dates.push(row.get(6)?);
                if episode == total {
                    State::Completed
                } else {
                    State::Active
                }
            }
            Action::Undo => {
                r.dates.pop();
                State::Active
            }
            Action::Pause => State::Paused,
            Action::Resume => State::Active,
            Action::End => State::Ended,
            Action::Cancel => State::Cancelled,
            Action::Start => return Err(invalid()),
        }
    }
    Ok(result)
}
pub fn append(
    db: &mut Connection,
    anime_id: i64,
    last_id: Option<String>,
    action: Action,
    episode: Option<i64>,
) -> Result<Vec<Round>> {
    let tx = db.transaction()?;
    let (watched,total):(i64,i64)=tx.query_row("SELECT watchedEpisodes,totalEpisodes FROM animes WHERE id=?1 AND deletedAt IS NULL AND subjectType IN ('anime','live_action')",[anime_id],|r|Ok((r.get(0)?,r.get(1)?)))?;
    let rounds = list(&tx, anime_id)?;
    let last = rounds.last();
    if last.map(|r| &r.last_id) != last_id.as_ref() || last.is_some_and(|r| !r.accepts(action)) {
        return Err(invalid());
    }
    let id = uuid::Uuid::new_v4().to_string();
    let (round_id, next, total) = if action == Action::Start {
        if total < 1 || watched < total {
            return Err(invalid());
        }
        (&id, 0, total)
    } else {
        let r = last.ok_or_else(invalid)?;
        (
            &r.round_id,
            r.dates.len() as i64 + i64::from(matches!(action, Action::Manual | Action::Playback)),
            r.total,
        )
    };
    if action == Action::Playback && episode != Some(next) {
        return Err(invalid());
    }
    let seq = last.map_or(1, |r| r.sequence + 1);
    tx.execute("INSERT INTO rewatch_events(id,animeId,sequence,roundId,action,episode,total,recordedAt) VALUES(?1,?2,?3,?4,?5,?6,?7,?8)",params![id,anime_id,seq,round_id,serde_json::json!(action).as_str(),next,total,chrono::Utc::now().to_rfc3339()])?;
    let result = list(&tx, anime_id)?;
    tx.commit()?;
    Ok(result)
}
/// Negative identifiers are virtual calendar rows. Mutations always go through append.
pub fn calendar(db: &Connection) -> Result<Vec<crate::watch_records::WatchRecordRow>> {
    let mut stmt=db.prepare("SELECT DISTINCT a.id,a.title,COALESCE(a.coverUrl,''),a.status FROM animes a JOIN rewatch_events e ON e.animeId=a.id WHERE a.deletedAt IS NULL AND a.subjectType IN ('anime','live_action') ORDER BY a.id")?;
    let mut rows = stmt.query([])?;
    let mut entries = vec![];
    while let Some(row) = rows.next()? {
        let anime_id = row.get(0)?;
        for round in list(db, anime_id)? {
            for (index, date) in round.dates.into_iter().enumerate() {
                let normalized_date = chrono::DateTime::parse_from_rfc3339(&date).ok().map(|d| {
                    d.with_timezone(&chrono::Local)
                        .format("%Y-%m-%d")
                        .to_string()
                });
                entries.push(crate::watch_records::WatchRecordRow {
                    id: -(entries.len() as i64) - 1,
                    anime_id,
                    anime_title: row.get(1)?,
                    anime_cover_url: row.get(2)?,
                    anime_status: row.get(3)?,
                    anime_total_episodes: round.total,
                    episode: index as i64 + 1,
                    status: Some(format!("第 {} 遍", round.number)),
                    record_date: Some(date),
                    normalized_date,
                    record_sync_id: None,
                    original_record_date: None,
                    record_date_edited_at: None,
                });
            }
        }
    }
    Ok(entries)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn independent_progress_and_stale_callbacks() {
        let mut db = Connection::open_in_memory().unwrap();
        crate::schema::apply_sync_schema(&db).unwrap();
        db.execute("INSERT INTO animes(id,title,status,watchedEpisodes,totalEpisodes,subjectType,rating,createdAt) VALUES(1,'A','看完',2,2,'live_action',90,'now')",[]).unwrap();
        let mut last = None;
        for action in [
            Action::Start,
            Action::Cancel,
            Action::Start,
            Action::Manual,
            Action::Pause,
            Action::Resume,
            Action::Playback,
            Action::Undo,
            Action::End,
            Action::Start,
        ] {
            let rs = append(&mut db, 1, last.clone(), action, Some(2)).unwrap();
            assert!(append(&mut db, 1, last, Action::Manual, None).is_err());
            last = Some(rs.last().unwrap().last_id.clone());
        }
        let rs = list(&db, 1).unwrap();
        assert_eq!(rs.last().unwrap().number, 3);
        assert_eq!(rs[1].dates.len(), 1);
        assert_eq!(calendar(&db).unwrap().len(), 1);
        assert!(append(&mut db, 1, last, Action::Playback, Some(2)).is_err());
        assert_eq!(db.query_row("SELECT count(*) FROM animes WHERE watchedEpisodes=2 AND rating=90 AND status='看完'",[],|r|r.get::<_,i64>(0)).unwrap(),1);
    }
}

#[test]
fn merge_remaps_and_rejects_offline_forks() {
    use serde_json::json;
    let a = json!({"animes":[{"id":2,"title":"同名","subjectType":"anime","externalSource":"bangumi","externalId":"5"}],"rewatch_events":[{"id":"a","animeId":2,"sequence":1,"action":"START","roundId":"a","total":12,"episode":0,"recordedAt":"2026-12-01"}]});
    let mut b = a.clone();
    b["animes"][0]["id"] = json!(7);
    b["rewatch_events"][0]["animeId"] = json!(7);
    let merge = |b: &serde_json::Value| {
        crate::merger::merge_native_snapshots(
            a.as_object().unwrap(),
            b.as_object().unwrap(),
            true,
            false,
        )
    };
    assert_eq!(
        merge(&b).unwrap()["rewatch_events"]
            .as_array()
            .unwrap()
            .len(),
        1
    );
    b["rewatch_events"][0]["id"] = json!("b");
    assert!(merge(&b).is_err());
}
