export default defineNuxtConfig({
  ssr: false,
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
