import { useEffect, useRef, useState } from 'react'
import { studioApi } from '../api'

export function useLocalCastControl(token: string | undefined, onCasting: () => void) {
  const [devices, setDevices] = useState<{ id: string; name: string }[]>([])
  const [status, setStatus] = useState('')
  const [busy, setBusy] = useState(false)
  const [casting, setCasting] = useState(false)
  const castingRef = useRef(false)
  const latestToken = useRef(token)
  latestToken.current = token
  useEffect(() => {
    setCasting(false)
    setStatus('')
    setDevices([])
    return () => {
      if (castingRef.current) {
        castingRef.current = false
        void studioApi.localCastStop().catch(error => console.warn('离开放映时停止投屏失败', error))
      }
    }
  }, [token])

  async function find() {
    setBusy(true)
    try {
      const list = await studioApi.localCastDevices()
      setDevices(list)
      setStatus(list.length ? '' : '暂未发现设备，请检查是否处于同一局域网。')
    } catch (error) {
      setStatus(typeof error === 'string' ? error : '暂时无法查找投屏设备')
    } finally {
      setBusy(false)
    }
  }

  async function start(id: string, name: string) {
    if (!token) return
    setBusy(true)
    try {
      await studioApi.localCastStart(token, id)
      if (latestToken.current !== token) {
        await studioApi.localCastStop()
        return
      }
      castingRef.current = true
      setCasting(true)
      onCasting()
      setStatus('正在投屏到 ' + name)
    } catch (error) {
      setStatus(typeof error === 'string' ? error : '暂时无法开始投屏')
    } finally {
      setBusy(false)
    }
  }

  async function stop() {
    setBusy(true)
    try {
      await studioApi.localCastStop()
      castingRef.current = false
      setCasting(false)
      setStatus('已停止投屏')
    } catch (error) {
      setStatus(typeof error === 'string' ? error : '暂时无法停止投屏')
    } finally {
      setBusy(false)
    }
  }

  return token && (
    <details>
      <summary>局域网投屏</summary>
      <p>视频会从开头在所选设备播放。</p>
      {casting
        ? <button type="button" disabled={busy} onClick={() => void stop()}>停止投屏</button>
        : <>
          <button type="button" disabled={busy} onClick={() => void find()}>{busy ? '请稍候…' : '查找投屏设备'}</button>
          {devices.map(device => <button type="button" key={device.id} disabled={busy}
            onClick={() => void start(device.id, device.name)}>{device.name}</button>)}
        </>}
      {status && <div role="status">{status}</div>}
    </details>
  )
}
