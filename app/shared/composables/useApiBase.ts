export function useApiBase() {
  return useRuntimeConfig().public.apiBase.trim() || '/backend'
}
