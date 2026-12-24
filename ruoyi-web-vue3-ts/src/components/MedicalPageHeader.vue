<template>
  <header class="medical-page-header">
    <div class="medical-page-heading">
      <h2 class="page-title">{{ title }}</h2>
      <p v-if="description || $slots.description" class="subtitle">
        <slot name="description">{{ description }}</slot>
      </p>
    </div>
    <div v-if="$slots.actions" class="medical-page-actions">
      <slot name="actions"></slot>
    </div>
  </header>
</template>

<script setup lang="ts">
/**
 * Shared page heading. Only presents title/description/actions; pages keep
 * their own data loading, permissions and tools.
 */
withDefaults(defineProps<{ title: string; description?: string }>(), { description: "" });
</script>
