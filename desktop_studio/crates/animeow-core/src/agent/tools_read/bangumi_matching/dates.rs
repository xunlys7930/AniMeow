use chrono::Datelike;

#[derive(Debug, Clone, Copy)]
enum ParsedDate {
    Full(chrono::NaiveDate),
    YearMonth(i32, u32),
    Year(i32),
}

fn parse_release_date_normalized(raw: &str) -> Option<ParsedDate> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    // 兼容历史库/JS 序列化出的 UTC ISO 时间戳（如 `2016-07-05T16:00:00.000Z` 实际为东八区 `2016-07-06` 零点）
    if trimmed.contains('T') && (trimmed.ends_with('Z') || trimmed.ends_with('z') || trimmed.ends_with("+00:00")) {
        if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(trimmed) {
            let utc = dt.with_timezone(&chrono::Utc);
            let shifted = utc + chrono::Duration::hours(8);
            return Some(ParsedDate::Full(shifted.date_naive()));
        }
    }
    let digits: String = trimmed
        .chars()
        .map(|c| if c.is_ascii_digit() { c } else { '-' })
        .collect();
    let parts: Vec<&str> = digits.split('-').filter(|s| !s.is_empty()).collect();
    if parts.is_empty() || parts[0].len() != 4 {
        return None;
    }
    let y: i32 = parts[0].parse().ok()?;
    let m: Option<u32> = parts.get(1).and_then(|s| s.parse().ok()).filter(|&m| (1..=12).contains(&m));
    let d: Option<u32> = parts.get(2).and_then(|s| s.parse().ok()).filter(|&d| (1..=31).contains(&d));
    match (m, d) {
        (Some(mm), Some(dd)) => chrono::NaiveDate::from_ymd_opt(y, mm, dd)
            .map(ParsedDate::Full)
            .or(Some(ParsedDate::YearMonth(y, mm))),
        (Some(mm), None) => Some(ParsedDate::YearMonth(y, mm)),
        _ => Some(ParsedDate::Year(y)),
    }
}

pub fn compare_dates(a: &str, b: &str) -> &'static str {
    let (Some(pa), Some(pb)) = (parse_release_date_normalized(a), parse_release_date_normalized(b)) else {
        return "unknown";
    };
    match (pa, pb) {
        (ParsedDate::Full(da), ParsedDate::Full(db)) => {
            let diff = (da - db).num_days().abs();
            // ±1 天容差：同时覆盖 UTC+8/JST+9 跨日与日本深夜 25:00/26:00 放送导致的跨日/跨月/跨年偏差
            if diff <= 1 {
                "exact"
            } else if diff <= 31 {
                "month"
            } else if diff <= 365 {
                "year"
            } else {
                "mismatch"
            }
        }
        (ParsedDate::Full(da), ParsedDate::YearMonth(yb, mb))
        | (ParsedDate::YearMonth(yb, mb), ParsedDate::Full(da)) => {
            if da.year() == yb && da.month() == mb {
                "month"
            } else if da.year() == yb {
                "year"
            } else {
                "mismatch"
            }
        }
        (ParsedDate::YearMonth(ya, ma), ParsedDate::YearMonth(yb, mb)) => {
            if ya == yb && ma == mb {
                "month"
            } else if ya == yb {
                "year"
            } else {
                "mismatch"
            }
        }
        (pa, pb) => {
            let ya = match pa {
                ParsedDate::Full(d) => d.year(),
                ParsedDate::YearMonth(y, _) | ParsedDate::Year(y) => y,
            };
            let yb = match pb {
                ParsedDate::Full(d) => d.year(),
                ParsedDate::YearMonth(y, _) | ParsedDate::Year(y) => y,
            };
            if ya == yb {
                "year"
            } else {
                "mismatch"
            }
        }
    }
}
