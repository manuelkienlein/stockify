<script setup lang="ts">
useSeoMeta({ title: 'Performance-Analyse | Stockify' })
</script>

<template>
  <div>
    <header class="view-heading">
      <div>
        <h1>Performance-Analyse</h1>
        <p class="view-subtitle">Depotwert, Rendite und Risiko im Zeitverlauf.</p>
      </div>
      <UButton to="/jahresberichte" color="neutral" variant="outline" icon="i-lucide-calendar-range"
        >Jahresberichte</UButton
      >
    </header>

    <PortfolioHistoryPanel />
  </div>
</template>
