use serde::Serialize;
use tauri::{AppHandle, State};
use windows::{
    core::HSTRING,
    Devices::Enumeration::DeviceInformation,
    Media::{
        Casting::{CastingConnection, CastingConnectionErrorStatus, CastingDevice, CastingPlaybackTypes},
        Core::MediaSource,
        Playback::MediaPlayer,
    },
    Storage::StorageFile,
};

#[derive(Default)]
pub struct CastSession(pub tokio::sync::Mutex<Option<ActiveCast>>);

pub struct ActiveCast {
    connection: CastingConnection,
    _player: MediaPlayer,
}

#[derive(Serialize)]
pub struct CastDevice {
    id: String,
    name: String,
}

fn cast_error(error: windows::core::Error) -> String {
    eprintln!("Windows media casting: {error}");
    "Windows 暂时无法连接投屏设备".into()
}

#[tauri::command]
pub async fn local_cast_devices() -> Result<Vec<CastDevice>, String> {
    let selector = CastingDevice::GetDeviceSelector(CastingPlaybackTypes::Video).map_err(cast_error)?;
    let devices = DeviceInformation::FindAllAsyncAqsFilter(&selector)
        .map_err(cast_error)?.await.map_err(cast_error)?;
    let mut rows = Vec::new();
    for index in 0..devices.Size().map_err(cast_error)? {
        let item = devices.GetAt(index).map_err(cast_error)?;
        rows.push(CastDevice {
            id: item.Id().map_err(cast_error)?.to_string(),
            name: item.Name().map_err(cast_error)?.to_string(),
        });
    }
    Ok(rows)
}

#[tauri::command]
pub async fn local_cast_start(
    app: AppHandle,
    studio: State<'_, super::StudioState>,
    state: State<'_, CastSession>,
    media_token: String,
    device_id: String,
) -> Result<(), String> {
    let path = studio.media_server.registered_file(&media_token)
        .ok_or_else(|| "本地文件已关闭，请重新打开后投屏".to_string())?;
    let mut active = state.0.lock().await;
    if active.is_some() {
        return Err("请先停止当前投屏".into());
    }
    let device = CastingDevice::FromIdAsync(&HSTRING::from(device_id))
        .map_err(cast_error)?.await.map_err(cast_error)?;
    let player = {
        let file = StorageFile::GetFileFromPathAsync(&HSTRING::from(path.to_string_lossy().as_ref()))
            .map_err(cast_error)?.await.map_err(cast_error)?;
        let player = MediaPlayer::new().map_err(cast_error)?;
        let source = MediaSource::CreateFromStorageFile(&file).map_err(cast_error)?;
        player.SetSource(&source).map_err(cast_error)?;
        player
    };
    let connection = device.CreateCastingConnection().map_err(cast_error)?;
    let casting_source = player.GetAsCastingSource().map_err(cast_error)?;
    let request_connection = connection.clone();
    let (sender, receiver) = tokio::sync::oneshot::channel();
    app.run_on_main_thread(move || {
        if sender.send(request_connection.RequestStartCastingAsync(&casting_source)).is_err() {
            eprintln!("Casting request caller disconnected");
        }
    }).map_err(|error| format!("打开投屏会话失败：{error}"))?;
    let operation = receiver.await.map_err(|_| "投屏设备未响应".to_string())?.map_err(cast_error)?;
    let status = operation.await.map_err(cast_error)?;
    if status != CastingConnectionErrorStatus::Succeeded {
        return Err("设备未能开始播放，请确认同一局域网和设备格式支持".into());
    }
    if let Err(error) = player.Play() {
        if let Err(disconnect_error) = connection.DisconnectAsync() {
            eprintln!("清理未开始的投屏连接失败：{disconnect_error}");
        }
        return Err(cast_error(error));
    }
    *active = Some(ActiveCast { connection, _player: player });
    Ok(())
}

#[tauri::command]
pub async fn local_cast_stop(state: State<'_, CastSession>) -> Result<(), String> {
    let mut active = state.0.lock().await;
    if let Some(session) = active.as_ref() {
        let response = session.connection.DisconnectAsync().map_err(cast_error)?.await.map_err(cast_error)?;
        if response != CastingConnectionErrorStatus::Succeeded {
            return Err("设备未能断开，请重试".into());
        }
        *active = None;
    }
    Ok(())
}
