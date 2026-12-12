type WatchlistApi = { setWatched: (id: string, value: boolean) => Promise<unknown> }

// Apply the acknowledged change to the latest list so concurrent edits of other IDs survive.
export async function changeWatched(
  api: WatchlistApi,
  id: string,
  read: () => string[],
  commit: (ids: string[]) => void,
) {
  const add = !read().includes(id)
  await api.setWatched(id, add)
  const current = read()
  commit(add ? [...new Set([...current, id])] : current.filter((value) => value !== id))
}
