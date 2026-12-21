<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import type { DropdownMenuItem } from '@nuxt/ui'
import {
  authReturnPath,
  isAdminPage,
  isSettingsPage,
  settingsNavigation,
  type NavigationGroup,
} from '~/features/auth/utils/auth-navigation'
import { longDate } from '~/shared/utils/format'

// The layout decides whether NuxtPage mounts. Its deferred route would stall if the depot failed to load.
const route = useRouter().currentRoute
const auth = useAuth()
const { unread, refreshCount } = useNotificationCount()
const inboxPage = computed(() => isActive(pagePaths.notifications))
const inboxLabel = computed(() => (unread.value ? `Postfach, ${unread.value} ungelesen` : 'Postfach'))
let inboxTimer: number | undefined
function checkInbox() {
  if (!document.hidden) void refreshCount()
}
watch(
  () => auth.user.value?.id,
  () => refreshCount(true),
  { immediate: true },
)
const settingsPage = computed(() => isSettingsPage(route.value.path))
const workspacePath = ref<string>(pagePaths.home)
const toast = useToast()
const { catalog, loadCatalog, searchCatalog } = useInstrumentCatalog()
const { stale, backendStatus, initializeBackend, checkBackend, refreshBackend, resetPortfolio, serverSummary } =
  usePortfolio()
const searchOpen = ref(false)
const menuOpen = ref(false)
const portfolioMenuOpen = ref(false)
const sidebar = useTemplateRef<HTMLElement>('sidebar')
function closeNavigation() {
  menuOpen.value = false
  nextTick(() => document.querySelector<HTMLElement>('.mobile-menu')?.focus())
}
watch(menuOpen, async (open, _, cleanup) => {
  if (!open) return
  portfolioMenuOpen.value = false
  const desktop = window.matchMedia('(min-width:761px)')
  const resize = () => {
    if (desktop.matches) menuOpen.value = false
  }
  desktop.addEventListener('change', resize)
  cleanup(() => desktop.removeEventListener('change', resize))
  await nextTick()
  if (!menuOpen.value) return
  const active =
    sidebar.value?.querySelector<HTMLElement>('.nav-item--active') ??
    sidebar.value?.querySelector<HTMLElement>('.nav-item')
  active?.focus({ preventScroll: true })
  active?.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'instant' })
})
const accountMenuOpen = ref(false)
const search = ref('')
const signingOut = ref(false)
let healthTimer: number | undefined

const workspaceGroups: NavigationGroup[] = [
  {
    title: 'PORTFOLIO',
    items: [
      { title: 'Übersicht', path: pagePaths.home, icon: 'i-lucide-layout-dashboard' },
      { title: 'Positionen', path: pagePaths.positions, icon: 'i-lucide-wallet' },
      { title: 'Transaktionen', path: pagePaths.transactions, icon: 'i-lucide-arrow-left-right' },
      { title: 'Steuern', path: pagePaths.taxes, icon: 'i-lucide-receipt-text' },
    ],
  },
  {
    title: 'ANALYSE',
    items: [
      { title: 'Performance', path: pagePaths.performance, icon: 'i-lucide-chart-no-axes-combined' },
      { title: 'Jahresberichte', path: pagePaths.annualReports, icon: 'i-lucide-calendar-range' },
      { title: 'Research', path: pagePaths.research, icon: 'i-lucide-search' },
      { title: 'Watchlist', path: pagePaths.watchlist, icon: 'i-lucide-bookmark' },
      { title: 'Kursalarme', path: pagePaths.priceAlerts, icon: 'i-lucide-bell-ring' },
    ],
  },
]
const groups = computed(() => (settingsPage.value ? settingsNavigation(auth.user.value?.role) : workspaceGroups))

function isActive(path: string) {
  const active = route.value.path.toLowerCase().replace(/\/$/, '') || '/'
  return active === path || active.startsWith(`${path}/`)
}

const current = computed(() => groups.value.flatMap((group) => group.items).find((item) => isActive(item.path)))
const requiresCatalog = computed(
  () =>
    current.value?.path === pagePaths.research ||
    current.value?.path === pagePaths.watchlist ||
    current.value?.path === pagePaths.priceAlerts,
)
const canShowPage = computed(() => {
  if (settingsPage.value || inboxPage.value)
    return !!auth.user.value && (!isAdminPage(route.value.path) || auth.user.value.role === 'ADMIN')
  return backendStatus.value === 'ready' && (!requiresCatalog.value || !!catalog.value)
})
const catalogFailed = ref(false)
const catalogRetry = ref(0)
watch(
  [requiresCatalog, catalog, backendStatus, catalogRetry],
  async ([needed, items, status], _, onCleanup) => {
    catalogFailed.value = false
    if (!needed || items || status !== 'ready') return
    let active = true
    onCleanup(() => {
      active = false
    })
    try {
      await loadCatalog()
    } catch {
      if (active) catalogFailed.value = true
    }
  },
  { immediate: true },
)

const searchResults = shallowRef<Awaited<ReturnType<typeof searchCatalog>>>([])
const searchStatus = ref<'idle' | 'loading' | 'error'>('idle')
watch([searchOpen, search], ([open, term], _, onCleanup) => {
  searchResults.value = []
  if (!open) return
  const controller = new AbortController()
  searchStatus.value = 'loading'
  const timer = setTimeout(
    async () => {
      try {
        const rows = await searchCatalog(term.trim(), controller.signal)
        if (controller.signal.aborted) return
        searchResults.value = rows
        searchStatus.value = 'idle'
      } catch {
        if (!controller.signal.aborted) searchStatus.value = 'error'
      }
    },
    term ? 220 : 0,
  )
  onCleanup(() => {
    clearTimeout(timer)
    controller.abort()
  })
})

function openSearch() {
  if (backendStatus.value !== 'ready') return
  search.value = ''
  portfolioMenuOpen.value = false
  searchOpen.value = true
}

function handleShortcut(event: KeyboardEvent) {
  if (
    !settingsPage.value &&
    !menuOpen.value &&
    backendStatus.value === 'ready' &&
    (event.metaKey || event.ctrlKey) &&
    event.key.toLowerCase() === 'k'
  ) {
    event.preventDefault()
    openSearch()
  }
  if (!menuOpen.value || accountMenuOpen.value || event.defaultPrevented) return
  if (event.key === 'Escape') closeNavigation()
  if (event.key === 'Tab' && sidebar.value) {
    const focusable = [...sidebar.value.querySelectorAll<HTMLElement>('a[href],button:not(:disabled)')].filter(
      (el) => el.offsetWidth,
    )
    const first = focusable.at(0),
      last = focusable.at(-1)
    if (event.shiftKey && document.activeElement === first) {
      event.preventDefault()
      last?.focus()
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault()
      first?.focus()
    }
  }
}

function checkVisibleBackend() {
  if (document.hidden) return
  if (settingsPage.value) void auth.checkSession(true)
  else void checkBackend()
}

async function signOut() {
  if (signingOut.value) return
  signingOut.value = true
  try {
    await auth.logOut()
  } catch {
    toast.add({ title: 'Abmelden fehlgeschlagen', description: 'Prüfe die Verbindung zum Backend.', color: 'error' })
  } finally {
    signingOut.value = false
  }
}

const accountItems = computed<DropdownMenuItem[][]>(() => [
  [
    { type: 'label', label: auth.user.value?.email },
    { type: 'label', label: auth.user.value?.role === 'ADMIN' ? 'Administrator' : 'Benutzer' },
  ],
  [{ label: 'Abmelden', icon: 'i-lucide-log-out', disabled: signingOut.value, onSelect: signOut }],
])

if (import.meta.client) {
  watch(
    [() => auth.user.value?.id, () => auth.user.value?.role, settingsPage, () => auth.user.value?.portfolioId],
    ([id, role, settings, portfolio], [previousId, , , previousPortfolio]) => {
      if (!id) {
        resetPortfolio()
        void navigateTo(
          { path: pagePaths.login, query: { redirect: authReturnPath(route.value.fullPath) } },
          { replace: true },
        )
      } else if (!settings) {
        void initializeBackend()
      } else {
        if (previousId && (previousId !== id || previousPortfolio !== portfolio)) {
          resetPortfolio()
          workspacePath.value = pagePaths.home
        }
        if (isAdminPage(route.value.path) && role !== 'ADMIN') void navigateTo(pagePaths.account, { replace: true })
      }
    },
    { immediate: true },
  )
}

onMounted(() => {
  inboxTimer = window.setInterval(checkInbox, 30_000)
  document.addEventListener('visibilitychange', checkInbox)
  window.addEventListener('keydown', handleShortcut)
  window.addEventListener('focus', checkVisibleBackend)
  document.addEventListener('visibilitychange', checkVisibleBackend)
  healthTimer = window.setInterval(checkVisibleBackend, 10_000)
})
onBeforeUnmount(() => {
  window.clearInterval(inboxTimer)
  document.removeEventListener('visibilitychange', checkInbox)
  window.removeEventListener('keydown', handleShortcut)
  window.removeEventListener('focus', checkVisibleBackend)
  document.removeEventListener('visibilitychange', checkVisibleBackend)
  window.clearInterval(healthTimer)
})
watch(route, (to, from) => {
  portfolioMenuOpen.value = false
  if (isSettingsPage(to.path) && !isSettingsPage(from.path)) workspacePath.value = authReturnPath(from.fullPath)
  if (menuOpen.value) {
    menuOpen.value = false
    nextTick(() => document.getElementById('main-content')?.focus())
  }
  searchOpen.value = false
})
watch(backendStatus, (status) => {
  if (status !== 'ready') searchOpen.value = false
})
</script>

<template>
  <div class="workspace">
    <div v-if="menuOpen" class="nav-backdrop" aria-hidden="true" @click="closeNavigation" />
    <aside
      ref="sidebar"
      id="workspace-navigation"
      :role="menuOpen ? 'dialog' : undefined"
      :aria-modal="menuOpen || undefined"
      aria-label="Navigation"
      class="sidebar"
      :class="{ 'sidebar--open': menuOpen }"
    >
      <UButton
        v-if="menuOpen"
        class="absolute top-5 right-2"
        aria-label="Menü schließen"
        variant="ghost"
        color="neutral"
        icon="i-lucide-x"
        @click="closeNavigation"
      />
      <NuxtLink
        class="brand"
        :to="pagePaths.home"
        @click="menuOpen && route.fullPath === pagePaths.home && closeNavigation()"
        aria-label="Stockify – Übersicht"
      >
        <span class="brand-mark"><UIcon name="i-lucide-chart-no-axes-combined" /></span>
        <span>Stockify</span>
      </NuxtLink>

      <nav
        :key="String(settingsPage)"
        class="nav-groups"
        :aria-label="settingsPage ? 'Einstellungen' : 'Hauptnavigation'"
      >
        <NuxtLink v-if="settingsPage" class="nav-item nav-back" :to="workspacePath">
          <UIcon name="i-lucide-arrow-left" class="nav-icon" />Zum Arbeitsbereich
        </NuxtLink>
        <div v-for="group in groups" :key="group.title" class="nav-group">
          <div class="nav-title">{{ group.title }}</div>
          <NuxtLink
            v-for="item in group.items"
            :key="item.path"
            :to="item.path"
            class="nav-item"
            @click="menuOpen && route.fullPath === item.path && closeNavigation()"
            :class="{ 'nav-item--active': isActive(item.path) }"
            :aria-current="isActive(item.path) ? 'page' : undefined"
          >
            <UIcon :name="item.icon" class="nav-icon" />{{ item.title }}
          </NuxtLink>
        </div>
      </nav>

      <div v-if="auth.user.value" class="sidebar-foot">
        <NuxtLink
          v-if="!settingsPage"
          :to="pagePaths.notifications"
          class="nav-item"
          :class="{ 'nav-item--active': inboxPage }"
          :aria-label="inboxLabel"
          @click="menuOpen && inboxPage && closeNavigation()"
        >
          <UIcon name="i-lucide-inbox" class="nav-icon" />Postfach
          <span v-if="unread" class="inbox-count">{{ unread > 99 ? '99+' : unread }}</span>
        </NuxtLink>
        <NuxtLink v-if="!settingsPage" :to="pagePaths.account" class="nav-item mb-2">
          <UIcon name="i-lucide-settings" class="nav-icon" />Einstellungen
        </NuxtLink>
        <UDropdownMenu
          v-model:open="accountMenuOpen"
          :items="accountItems"
          :content="{ side: 'top', align: 'start' }"
          :portal="false"
        >
          <button type="button" class="account-trigger">
            <UIcon name="i-lucide-circle-user-round" class="account-icon" />
            <span class="account-details">
              <strong>{{ auth.user.value.email }}</strong>
              <small>{{ auth.user.value.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}</small>
            </span>
            <UIcon name="i-lucide-chevrons-up-down" class="account-chevron" />
          </button>
        </UDropdownMenu>
      </div>
    </aside>

    <div class="work-area" :inert="menuOpen">
      <header class="topbar">
        <div class="topbar-start">
          <UButton
            class="mobile-menu"
            icon="i-lucide-menu"
            variant="ghost"
            color="neutral"
            aria-label="Menü öffnen"
            aria-controls="workspace-navigation"
            :aria-expanded="menuOpen"
            @click="menuOpen = !menuOpen"
          />
          <PortfolioSwitcher
            v-if="auth.user.value && !settingsPage"
            :key="auth.user.value.id"
            v-model:open="portfolioMenuOpen"
          />
          <div class="breadcrumbs" :class="{ 'workspace-path': !settingsPage }" aria-label="Aktueller Bereich">
            <span v-if="settingsPage">Einstellungen</span>
            <UIcon name="i-lucide-chevron-right" />
            <strong>{{ inboxPage ? 'Postfach' : (current?.title ?? 'Stockify') }}</strong>
          </div>
        </div>
        <div v-if="!settingsPage" class="topbar-actions">
          <button
            v-if="backendStatus === 'ready'"
            type="button"
            class="search-trigger"
            aria-label="Wertpapier suchen"
            @click="openSearch"
          >
            <UIcon name="i-lucide-search" /><span>Wertpapier suchen</span><kbd>⌘ K</kbd>
          </button>
          <div
            v-if="serverSummary"
            class="market-date"
            :title="`Stand der Depotbewertung in ${serverSummary.currency}`"
          >
            <UIcon name="i-lucide-calendar-days" aria-hidden="true" /> {{ longDate(serverSummary.asOf) }} ·
            {{ serverSummary.currency }}
          </div>
          <NuxtLink class="inbox-bell" :to="pagePaths.notifications" :aria-label="inboxLabel" :title="inboxLabel">
            <UIcon name="i-lucide-bell" />
            <span v-if="unread" class="inbox-dot" />
          </NuxtLink>
        </div>
      </header>

      <main
        :key="`${auth.user.value?.id}-${auth.user.value?.role}-${auth.user.value?.portfolioId}`"
        class="main-content"
        id="main-content"
        tabindex="-1"
      >
        <UAlert
          v-if="stale && !settingsPage && !inboxPage"
          role="status"
          color="warning"
          variant="subtle"
          class="mb-4"
          title="Depotdaten sind möglicherweise veraltet"
          description="Die Verbindung ist unterbrochen. Wir versuchen es erneut. Prüfe vor dem erneuten Senden den Buchungsstand."
        >
          <template #actions><UButton size="sm" label="Erneut versuchen" @click="checkBackend" /></template
        ></UAlert>
        <slot v-if="canShowPage" />
        <UAlert v-else-if="requiresCatalog && catalogFailed" color="error" title="Katalog konnte nicht geladen werden">
          <template #actions><UButton label="Erneut laden" @click="catalogRetry++" /></template>
        </UAlert>
        <UAlert
          v-else-if="backendStatus === 'error'"
          color="error"
          variant="subtle"
          icon="i-lucide-circle-alert"
          title="Das Depot ist nicht erreichbar"
        >
          <template #description>
            <p>
              Prüfe deine Verbindung und versuche es erneut. Wende dich bei anhaltenden Problemen an die Verwaltung.
            </p>
            <UButton
              class="mt-2"
              size="sm"
              color="neutral"
              variant="outline"
              label="Erneut laden"
              @click="refreshBackend"
            />
          </template>
        </UAlert>
        <UAlert
          v-else
          color="neutral"
          variant="subtle"
          icon="i-lucide-loader-circle"
          description="Depot wird geladen …"
        />
      </main>
    </div>

    <UModal
      v-if="!settingsPage && backendStatus === 'ready'"
      v-model:open="searchOpen"
      title="Wertpapier suchen"
      description="Nach Name, Ticker oder ISIN suchen."
    >
      <template #body>
        <UInput
          v-model="search"
          autofocus
          icon="i-lucide-search"
          type="search"
          size="lg"
          placeholder="Name, Ticker oder ISIN"
          aria-label="Wertpapier suchen"
          class="w-full"
        />
        <div class="search-results">
          <NuxtLink
            v-for="asset in searchResults"
            :key="asset.id"
            :to="pagePaths.researchInstrument(asset.id)"
            class="search-result"
            @click="searchOpen = false"
          >
            <span class="symbol-tile" :style="{ '--asset-color': asset.color }">{{ asset.initials }}</span>
            <span
              ><strong>{{ asset.name }}</strong
              ><small>{{ asset.symbol }} · {{ asset.isin }}</small></span
            >
            <UIcon name="i-lucide-chevron-right" class="result-icon" />
          </NuxtLink>
          <p v-if="searchStatus === 'error'" role="alert">Suche fehlgeschlagen.</p>
          <p v-else-if="searchStatus === 'loading'" role="status">Suche läuft …</p>
          <p v-else-if="!searchResults.length" class="empty-state">Keine passenden Wertpapiere.</p>
        </div>
      </template>
    </UModal>
  </div>
</template>

<style scoped>
.workspace {
  --sidebar-width: 230px;
  --topbar-height: 65px;
  min-height: 100dvh;
}
.sidebar {
  position: fixed;
  inset: 0 auto 0 0;
  width: var(--sidebar-width);
  z-index: 20;
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--line);
  background: white;
}
.brand {
  display: flex;
  gap: 11px;
  align-items: center;
  padding: 21px 24px;
  font-size: 22px;
  font-weight: 760;
  letter-spacing: -0.075em;
  width: fit-content;
}
.brand-mark {
  width: 35px;
  height: 35px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: linear-gradient(145deg, #7a61f5, #5937ed);
  color: white;
  font-size: 21px;
  box-shadow: 0 3px 7px #6245ef27;
}
.nav-groups {
  overflow-y: auto;
  grid-template-columns: minmax(0, 1fr);
  padding: 25px 14px;
  display: grid;
  gap: 28px;
}
.nav-group {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 4px;
}
.nav-back {
  margin-block: -12px;
}
.nav-title {
  color: var(--muted);
  padding: 0 11px 6px;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.095em;
}
.nav-item {
  overflow-wrap: anywhere;
  display: flex;
  align-items: center;
  gap: 11px;
  min-height: 42px;
  border-radius: 8px;
  padding: 7px 11px;
  color: #546176;
  font-size: 14px;
  font-weight: 530;
}
.nav-icon {
  font-size: 17px;
  flex: none;
}
.nav-item:hover {
  background: #f5f6fa;
  color: var(--ink);
}
.nav-item--active,
.nav-item--active:hover {
  background: #eeeaff;
  color: #5d43d9;
  font-weight: 650;
}
.sidebar-foot {
  margin-top: auto;
  padding: 14px;
}
.inbox-count {
  margin-left: auto;
  background: var(--primary);
  color: white;
  padding: 2px 6px;
  min-width: 20px;
  text-align: center;
  font-size: 11px;
  font-weight: 650;
  border-radius: 999px;
}
.inbox-bell {
  position: relative;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  color: var(--muted);
  font-size: 19px;
}
.inbox-bell:hover,
.inbox-bell.router-link-active {
  background: #f0edff;
  color: var(--primary);
}
.inbox-dot {
  position: absolute;
  top: 5px;
  right: 6px;
  width: 9px;
  height: 9px;
  border: 1.5px solid white;
  border-radius: 50%;
  background: var(--primary);
}
.account-trigger {
  display: flex;
  gap: 10px;
  align-items: center;
  width: 100%;
  background: #f8f7ff;
  border: 1px solid #eeebfd;
  border-radius: 9px;
  padding: 11px 10px;
  text-align: left;
  cursor: pointer;
}
.account-trigger:hover,
.account-trigger[data-state='open'] {
  background: #eeeaff;
}
.account-trigger:focus-visible {
  outline: 2px solid var(--primary);
  outline-offset: 2px;
}
.account-icon,
.account-chevron {
  flex: none;
  font-size: 17px;
}
.account-icon {
  color: var(--primary);
}
.account-chevron {
  color: var(--muted);
}
.account-details {
  flex: 1;
  min-width: 0;
}
.account-details strong {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.account-details strong,
.search-result strong {
  display: block;
  font-size: 13px;
  font-weight: 650;
}
.account-details small,
.search-result small {
  color: var(--muted);
  font-size: 12px;
  display: block;
}
.work-area {
  margin-left: var(--sidebar-width);
}
.topbar {
  background: #fffffffc;
  border-bottom: 1px solid var(--line);
  height: var(--topbar-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0 30px;
}
.topbar-start,
.topbar-actions,
.breadcrumbs {
  display: flex;
  align-items: center;
}
.topbar-start {
  flex: 1;
  min-width: 0;
  gap: 12px;
}
.breadcrumbs {
  min-width: 0;
  white-space: nowrap;
  gap: 10px;
  font-size: 13px;
  color: var(--muted);
}
.breadcrumbs strong {
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--ink);
  font-weight: 600;
}
.breadcrumbs [class*='iconify'] {
  color: #8b95a6;
}
.topbar-actions {
  flex-shrink: 0;
  gap: 18px;
}
.search-trigger {
  display: flex;
  gap: 8px;
  align-items: center;
  min-height: 35px;
  padding: 0 9px;
  background: #f8f9fc;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: var(--muted);
  font-size: 13px;
  cursor: pointer;
}
.search-trigger:hover {
  border-color: #bfb2f8;
}
.search-trigger kbd {
  border: 1px solid #e8eaf0;
  background: white;
  border-radius: 4px;
  font-family: inherit;
  margin-left: 12px;
  padding: 1px 5px;
  font-size: 11px;
}
.market-date {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--muted);
  white-space: nowrap;
  font-size: 12px;
}
.main-content {
  max-width: 1600px;
  margin: auto;
  padding: 29px 30px 42px;
  min-width: 0;
}
.mobile-menu {
  display: none;
}
.search-results {
  margin-top: 10px;
}
.search-result {
  border-radius: 8px;
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 9px;
}
.search-result:hover {
  background: var(--canvas);
}
.result-icon {
  color: var(--muted);
  margin-left: auto;
}

@media (max-width: 1100px) {
  .workspace {
    --sidebar-width: 205px;
  }
  .nav-item {
    padding-inline: 8px;
    gap: 8px;
    font-size: 13px;
  }
  .topbar {
    padding: 0 22px;
  }
  .main-content {
    padding-inline: 22px;
  }
}
@media (min-width: 761px) and (max-width: 1060px) {
  .market-date {
    display: none;
  }
}
@media (max-width: 760px) {
  .sidebar {
    visibility: hidden;
    transform: translateX(-100%);
    transition:
      transform 0.18s ease,
      visibility 0.18s;
    width: 230px;
  }
  .sidebar--open {
    /* Make links focusable on the opening frame, before the slide finishes. */
    transition-property: transform;
    visibility: visible;
    transform: translateX(0);
  }
  .nav-backdrop {
    position: fixed;
    inset: 0;
    background: #15192d66;
    z-index: 19;
    width: 100%;
  }
  .work-area {
    margin-left: 0;
  }
  .workspace {
    --topbar-height: 57px;
  }
  .topbar {
    gap: 8px;
    padding: 0 14px;
  }
  .topbar-start {
    gap: 5px;
  }
  .mobile-menu {
    display: inline-flex;
  }
  .topbar-actions {
    gap: 6px;
  }
  .main-content {
    padding: 21px 15px 32px;
  }
  .breadcrumbs:not(.workspace-path) > :not(strong),
  .market-date,
  .search-trigger kbd {
    display: none;
  }
}
@media (max-width: 640px), (min-width: 761px) and (max-width: 940px) {
  .search-trigger kbd,
  .search-trigger span:not(.iconify) {
    display: none;
  }
}
@media (max-width: 510px) {
  .workspace-path {
    display: none;
  }
}
@media (max-height: 520px) {
  .sidebar {
    overflow-y: auto;
  }
  .nav-groups {
    flex-shrink: 0;
    overflow-y: visible;
  }
}
@media (prefers-reduced-motion: reduce) {
  .sidebar {
    transition: none;
  }
}
</style>
