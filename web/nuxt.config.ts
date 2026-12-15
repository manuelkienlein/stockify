const componentFeatures = ['auth', 'catalog', 'portfolio', 'reports', 'research', 'transactions']

export default defineNuxtConfig({
  ssr: false,
  typescript: { tsConfig: { compilerOptions: { noUnusedLocals: true, noUnusedParameters: true } } },
  components: [
    { path: '~/shared/components', pathPrefix: false },
    ...componentFeatures.map((feature) => ({ path: '~/features/' + feature + '/components', pathPrefix: false })),
  ],
  imports: { dirs: ['shared/composables', 'features/*/composables'] },
  devtools: { enabled: false },
  modules: ['@nuxt/ui'],
  css: ['@fontsource-variable/inter', '~/assets/css/main.css'],
  ui: { fonts: false },
  colorMode: { preference: 'light', fallback: 'light' },
  icon: { serverBundle: { collections: ['lucide'] } },
  runtimeConfig: {
    // NUXT_BACKEND_BASE selects the upstream server for the Nuxt proxy.
    backendBase: 'http://127.0.0.1:8080',
    // NUXT_PUBLIC_API_BASE is visible to the browser. Keep credentials out of public config.
    public: { apiBase: '/backend' },
  },
  app: {
    head: {
      title: 'Stockify – Portfolio & Research',
      htmlAttrs: { lang: 'de' },
      meta: [{ name: 'description', content: 'Dein Portfolio, Transaktionen und Wertpapieranalysen.' }],
    },
  },
})
