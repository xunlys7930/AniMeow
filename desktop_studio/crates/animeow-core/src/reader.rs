use crate::{Result, StudioError};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    io::{Cursor, Read},
    time::Duration,
};

fn err(s: &str) -> StudioError {
    StudioError::InvalidInput(s.into())
}
const LIMIT: usize = 48 * 1024 * 1024;
pub fn unpack(data: &[u8]) -> Result<Value> {
    if data.is_empty() || data.len() > LIMIT {
        return Err(err("文件为空或超过 48 MB"));
    }
    let mut hash = Sha256::new();
    hash.update((data.len() as u64).to_be_bytes());
    hash.update(&data[..data.len().min(65536)]);
    if data.len() > 65536 {
        hash.update(&data[65536.max(data.len().saturating_sub(65536))..])
    }
    let fingerprint = hex::encode(hash.finalize())[..32].to_string();
    if !data.starts_with(b"PK") {
        let text = if let Some((encoding, offset)) = encoding_rs::Encoding::for_bom(data) {
            encoding.decode(&data[offset..]).0
        } else if let Ok(s) = std::str::from_utf8(data) {
            s.into()
        } else {
            encoding_rs::GBK.decode(data).0
        };
        if text.contains('\0') {
            return Err(err("无法识别文本编码"));
        }
        return Ok(json!({"fingerprint":fingerprint,"text":text}));
    }
    let mut zip = zip::ZipArchive::new(Cursor::new(data))?;
    if zip.len() > 12000 {
        return Err(err("电子书文件过多"));
    }
    let mut files = serde_json::Map::new();
    let mut budget = LIMIT;
    for i in 0..zip.len() {
        let entry = zip.by_index(i)?;
        let name = entry.name().to_string();
        let ext = name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
        if !matches!(ext.as_str(), "xhtml" | "html" | "htm" | "opf" | "xml") {
            continue;
        }
        let mut content = String::new();
        entry
            .take((budget.min(8388608) + 1) as u64)
            .read_to_string(&mut content)?;
        if content.len() > budget.min(8388608) {
            return Err(err("电子书正文过大"));
        }
        budget -= content.len();
        files.insert(name, Value::String(content));
    }
    Ok(json!({"fingerprint":fingerprint,"files":files}))
}

pub async fn online(
    query: String,
    book: Option<String>,
    file: Option<String>,
    edition: Option<String>,
) -> Result<Value> {
    let mut url =
        reqwest::Url::parse("https://n.novelia.cc/api/wenku").map_err(|_| err("书源地址无效"))?;
    let download = file.is_some();
    if let Some(id) = book {
        if id.is_empty()
            || id.len() > 120
            || id.contains(['/', '?', '#'])
            || id == ".."
            || id == "."
        {
            return Err(err("书籍编号无效"));
        }
        url.path_segments_mut()
            .map_err(|_| err("书籍地址无效"))?
            .push(&id);
        if let Some(volume) = file {
            let edition = edition.unwrap_or_default();
            if !matches!(edition.as_str(), "gpt" | "sakura" | "youdao" | "baidu")
                || !volume.to_lowercase().ends_with(".epub")
                || volume.len() > 512
            {
                return Err(err("请重新选择卷和译版"));
            }
            url.path_segments_mut()
                .map_err(|_| err("书籍地址无效"))?
                .push("file")
                .push(&volume);
            url.query_pairs_mut()
                .append_pair("mode", "zh")
                .append_pair("translationsMode", "priority")
                .append_pair("translations", &edition)
                .append_pair("filename", &volume);
        }
    } else {
        if download || query.trim().is_empty() {
            return Err(err("请输入书名"));
        }
        url.query_pairs_mut()
            .append_pair("query", query.trim())
            .append_pair("page", "0")
            .append_pair("pageSize", "20")
            .append_pair("level", "0");
    }
    let mut response = reqwest::Client::builder()
        .timeout(Duration::from_secs(60))
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|_| err("无法连接书源"))?
        .get(url)
        .send()
        .await
        .map_err(|_| err("书源连接失败，请稍后重试"))?;
    if !response.status().is_success() {
        return Err(err("书源暂时不可用，请稍后重试"));
    }
    let mut data = vec![];
    while let Some(bytes) = response
        .chunk()
        .await
        .map_err(|_| err("下载中断，请重试"))?
    {
        if data.len() + bytes.len() > if download { LIMIT } else { 2097152 } {
            return Err(err("书源内容过大"));
        }
        data.extend_from_slice(&bytes)
    }
    if download {
        if !data.starts_with(b"PK") {
            return Err(err("没有取得有效的电子书"));
        }
        tokio::task::spawn_blocking(move || unpack(&data))
            .await
            .map_err(|_| err("电子书处理失败"))?
    } else {
        Ok(serde_json::from_slice(&data)?)
    }
}

pub fn position(db: &mut Connection, id: i64, update: Option<Value>) -> Result<Value> {
    let tx = db.transaction()?;
    let valid:bool=tx.query_row("SELECT EXISTS(SELECT 1 FROM animes WHERE id=?1 AND deletedAt IS NULL AND subjectType='book')",[id],|r|r.get(0))?;
    if !valid {
        return Err(err("书籍已移除"));
    }
    let state=tx.query_row("SELECT fileFingerprint,chapterIndex,blockIndex,chapterTitle,updatedAt FROM book_reading_states WHERE animeId=?1",[id],|r|Ok(json!({"fingerprint":r.get::<_,Option<String>>(0)?,"chapter":r.get::<_,i64>(1)?,"block":r.get::<_,i64>(2)?,"title":r.get::<_,Option<String>>(3)?,"version":r.get::<_,String>(4)?}))).optional()?.unwrap_or(Value::Null);
    let Some(p) = update else { return Ok(state) };
    let fp = p["fingerprint"]
        .as_str()
        .ok_or_else(|| err("书籍指纹缺失"))?;
    if fp.len() != 32
        || !fp.bytes().all(|b| b.is_ascii_hexdigit())
        || p["version"] != state["version"]
        || (!state.is_null() && state["fingerprint"] != fp)
    {
        return Err(err("其他版本或设备已有阅读位置，本次只保存到本机"));
    }
    let n = p["chapter"].as_i64().unwrap_or(-1);
    let count = p["count"].as_i64().unwrap_or(0);
    let block = p["block"].as_i64().unwrap_or(-1);
    let title = p["title"].as_str().unwrap_or("");
    if n < 0 || n >= count || count > 100000 || block < 0 || title.len() > 2048 {
        return Err(err("章节信息无效"));
    }
    let now = chrono::Utc::now().to_rfc3339();
    tx.execute("INSERT INTO book_reading_states(animeId,fileFingerprint,chapterIndex,chapterTitle,totalChapters,blockIndex,charOffset,progressPermille,lastReadAt,updatedAt)
        VALUES(?1,?2,?3,?4,?5,?6,0,?7,?8,?8) ON CONFLICT(animeId) DO UPDATE SET chapterIndex=?3,chapterTitle=?4,totalChapters=?5,blockIndex=?6,charOffset=0,progressPermille=?7,lastReadAt=?8,updatedAt=?8",params![id,fp,n,title,count,block,p["progress"].as_i64().unwrap_or(0).clamp(0,1000),now])?;
    tx.commit()?;
    Ok(json!({"version":now}))
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn text_and_stale_position() {
        let data = unpack(b"abc").unwrap();
        assert_eq!(data["text"], "abc");
        let mut db = Connection::open_in_memory().unwrap();
        crate::schema::apply_sync_schema(&db).unwrap();
        db.execute("INSERT INTO animes(id,title,status,subjectType,createdAt) VALUES(7,'A','在读','book','now')",[]).unwrap();
        let p = json!({"fingerprint":data["fingerprint"],"chapter":1,"count":3,"block":2});
        position(&mut db, 7, Some(p.clone())).unwrap();
        assert!(position(&mut db, 7, Some(p)).is_err());
        assert_eq!(position(&mut db, 7, None).unwrap()["block"], 2);
    }
}
