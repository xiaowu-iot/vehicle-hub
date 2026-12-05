<script setup lang="ts">
defineProps<{ size?: number }>()
</script>

<template>
  <svg :width="size ?? 26" :height="size ?? 26" viewBox="0 0 32 32" aria-hidden="true">
    <rect width="32" height="32" rx="7" fill="#1f6feb" />
    <path d="M8 20.5h16l-1.6-6.2a2 2 0 0 0-1.9-1.5h-9a2 2 0 0 0-1.9 1.5z" fill="#fff" />
    <circle cx="11.5" cy="21.5" r="2.2" fill="#fff" stroke="#1f6feb" stroke-width="1.2" />
    <circle cx="20.5" cy="21.5" r="2.2" fill="#fff" stroke="#1f6feb" stroke-width="1.2" />
  </svg>
</template>
