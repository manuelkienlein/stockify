const componentFeatures = ['auth', 'catalog', 'portfolio', 'reports', 'research', 'transactions']

export default defineNuxtConfig({
  ssr: false,
  typescript: { tsConfig: { compilerOptions: { noUnusedLocals: true, noUnusedParameters: true } } },
  components: [
    { path: '~/shared/components', pathPrefix: false },
    ...componentFeatures.map((feature) => ({ path: '~/features/' + feature + '/components', pathPrefix: false })),
  ],
  imports: { dirs: ['shared/composables', 'features/*/composables'] },
  dir: { public: 'public-assets' },
  devtools: { enabled: false },
  modules: ['@nuxt/ui'],
  css: ['@fontsource-variable/inter', '~/assets/css/main.css'],
  ui: { fonts: false },
  colorMode: { preference: 'light', fallback: 'light' },
  icon: { serverBundle: { collections: ['lucide'] } },
  runtimeConfig: { backendBase: 'http://127.0.0.1:8080', public: { apiBase: '/backend' } },
  app: {
    head: {
      title: 'Stockify – Portfolio & Research',
      htmlAttrs: { lang: 'de' },
      meta: [{ name: 'description', content: 'Dein Portfolio, Transaktionen und Wertpapieranalysen.' }],
    },
  },
})
