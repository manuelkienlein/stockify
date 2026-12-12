import { authReturnPath, isAuthPage } from '~/features/auth/utils/auth-navigation'

export default defineNuxtRouteMiddleware(async (to) => {
  if (import.meta.server) return
  const publicPage = isAuthPage(to.path)
  const auth = useAuth()
  const user = await auth.checkSession()

  if (!user && !publicPage)
    return navigateTo(
      {
        path: '/login',
        query: { redirect: authReturnPath(to.fullPath) },
      },
      { replace: true },
    )
  if (to.path.startsWith('/admin/') && user?.role !== 'ADMIN') return navigateTo('/research', { replace: true })
  if (user && publicPage) return navigateTo(authReturnPath(to.query.redirect), { replace: true })
})
