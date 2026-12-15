import { initMotion } from './utils/motionBudget'
import { loadInitialDesktopSettings } from './utils/workspaceAppearance'
import { lazy, StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { App } from './App'
import { DeferredPane } from './components/DeferredPane'
import { StudioDialogProvider } from './components/StudioDialog'
import { parsePopoutRouteFromLocation } from './utils/popout'
import './styles.css'
import './styles/motion.css'
import './styles/studio240.css'
import './styles/performance.css'

const PopoutWindowHost = lazy(() =>
  import('./components/PopoutWindowHost').then((m) => ({ default: m.PopoutWindowHost }))
)
const initial = loadInitialDesktopSettings()
const root = document.documentElement
const popoutRoute = parsePopoutRouteFromLocation()
if (!popoutRoute) root.dataset.startup = 'true'
root.dataset.reduceMotion = String(initial.reduceMotion)
root.dataset.theme = initial.theme
root.dataset.fontScale = initial.fontScale
root.style.fontSize =
  initial.fontScale === 'compact' ? '11.5px' : initial.fontScale === 'comfortable' ? '15px' : '13px'
const disposeMotion = initMotion()
if (import.meta.hot) import.meta.hot.dispose(disposeMotion)

if (popoutRoute?.kind === 'agent-pill') {
  document.documentElement.setAttribute('data-popout-transparent', 'true')
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <StudioDialogProvider>
      {popoutRoute ? (
        <DeferredPane>
          <PopoutWindowHost route={popoutRoute} />
        </DeferredPane>
      ) : (
        <App />
      )}
    </StudioDialogProvider>
  </StrictMode>
)
