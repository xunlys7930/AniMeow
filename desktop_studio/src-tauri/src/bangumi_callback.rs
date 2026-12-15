use super::{
    bangumi_complete_oauth, load_cloud_session, map_err, PublicCloudSessionInfo, StudioState,
};
use tauri::{AppHandle, Emitter, Manager};
use url::Url;

pub(super) struct PendingBangumiOAuth {
    pub state: String,
    pub user_id: i64,
}

#[cfg(windows)]
pub(super) fn register_protocol() -> Result<(), String> {
    let exe = std::env::current_exe().map_err(map_err)?;
    let root = windows_registry::CURRENT_USER
        .create(r"Software\Classes\animeow")
        .map_err(map_err)?;
    root.set_string("", "URL:AniMeow Protocol").map_err(map_err)?;
    root.set_string("URL Protocol", "").map_err(map_err)?;
    root.create(r"shell\open\command")
        .and_then(|key| key.set_string("", format!("\"{}\" \"%1\"", exe.display())))
        .map_err(map_err)
}

fn callback_url(args: &[String]) -> Option<Url> {
    let [_, raw] = args else {
        return None;
    };
    let url = Url::parse(raw).ok()?;
    (url.scheme() == "animeow"
        && url.host_str() == Some("oauth")
        && url.path() == "/bangumi"
        && url.username().is_empty()
        && url.password().is_none()
        && url.port().is_none()
        && url.fragment().is_none()
        && !url.query_pairs().any(|(key, _)| key == "ticket"))
    .then_some(url)
}

fn matches_request(url: &Url, expected_state: &str) -> bool {
    let mut states = url.query_pairs().filter(|(key, _)| key == "state");
    match states.next() {
        Some((_, state)) if state == expected_state => states.next().is_none(),
        _ => false,
    }
}

pub(super) fn receive(app: &AppHandle, args: &[String]) {
    let Some(url) = callback_url(args) else {
        return;
    };
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let Some(state) = app.try_state::<StudioState>() else {
            return;
        };
        let mut pending = state.bangumi_oauth.lock().await;
        let Some(request) = pending
            .as_ref()
            .filter(|request| matches_request(&url, &request.state))
        else {
            return;
        };
        let result = complete(&state, &url, request).await;
        *pending = None;
        if let Err(error) = app.emit_to("main", "studio://bangumi-oauth-result", result) {
            eprintln!("无法通知主窗口 Bangumi 授权结果：{error}");
        }
    });
}

async fn complete(
    state: &StudioState,
    url: &Url,
    request: &PendingBangumiOAuth,
) -> Result<PublicCloudSessionInfo, String> {
    let session = load_cloud_session(&state.studio_data_dir).map_err(map_err)?;
    if session.map(|session| session.user_id) != Some(request.user_id) {
        return Err("追番喵登录账号已变更，请重新发起 Bangumi 授权".into());
    }
    bangumi_complete_oauth(&state.studio_data_dir, url.as_str(), Some(&request.state))
        .await
        .map_err(map_err)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_only_bangumi_callback_for_the_pending_state() {
        let parse = |raw: &str| callback_url(&["animeow-studio.exe".into(), raw.into()]);
        let callback = parse("animeow://oauth/bangumi?code=example&state=pending").unwrap();
        assert!(matches_request(&callback, "pending"));
        assert!(!matches_request(&callback, "older"));
        let cancelled = parse("animeow://oauth/bangumi?error=access_denied&state=pending").unwrap();
        assert!(matches_request(&cancelled, "pending"));
        let missing = parse("animeow://oauth/bangumi?code=example").unwrap();
        assert!(!matches_request(&missing, "pending"));
        let ambiguous = parse("animeow://oauth/bangumi?state=pending&state=other").unwrap();
        assert!(!matches_request(&ambiguous, "pending"));
        assert!(parse("animeow://oauth/other?state=pending").is_none());
        assert!(parse("https://oauth/bangumi?state=pending").is_none());
        assert!(parse("animeow://other/bangumi?state=pending").is_none());
        assert!(parse("animeow://oauth/bangumi?ticket=example&state=pending").is_none());
    }
}
