<template>
  <main class="auth-shell">
    <div class="auth-panel">
      <div class="auth-brand">
        <span><UIcon name="i-lucide-chart-no-axes-combined" /></span>
        Stockify
      </div>
      <slot />
    </div>
  </main>
</template>

<style scoped>
.auth-shell {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: var(--app-bg, #f6f7fb);
}
.auth-panel {
  width: min(100%, 410px);
  padding: clamp(20px, 5vw, 37px);
  border: 1px solid var(--line);
  border-radius: 16px;
  background: white;
}
.auth-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 24px;
  font-size: 1.23rem;
  font-weight: 750;
  color: var(--ink);
}
.auth-brand span {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: var(--primary);
  color: white;
}
</style>
