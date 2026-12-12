<script setup lang="ts">
const route = useRoute()
const id = route.query.id
await navigateTo(
  typeof id === 'string' && id ? '/admin/katalog/' + encodeURIComponent(id) + '/bearbeiten' : '/admin/katalog',
  { replace: true },
)
</script>
<template><div /></template>
