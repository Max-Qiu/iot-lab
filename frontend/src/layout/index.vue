<template>
  <div class="layout-container">
    <button v-if="!isCollapsed" class="backdrop" aria-label="关闭侧栏" @click="isCollapsed = true"></button>
    <Sidebar :is-collapsed="isCollapsed" />
    <div class="layout-main">
      <Header :is-collapsed="isCollapsed" @toggle-collapse="isCollapsed = !isCollapsed" />
      <main class="layout-content">
        <router-view :key="route.path" />
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import Sidebar from './components/Sidebar.vue'
import Header from './components/Header.vue'

const narrow = window.matchMedia('(max-width: 760px)')
const isCollapsed = ref(narrow.matches)
const route = useRoute()
watch(
  () => route.path,
  () => {
    if (narrow.matches) isCollapsed.value = true
  }
)
</script>

<style scoped>
.layout-container {
  display: flex;
  height: 100dvh;
}
.backdrop {
  display: none;
}
.layout-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.layout-content {
  flex: 1;
  overflow: auto;
  padding: 28px;
}
@media (max-width: 760px) {
  .backdrop {
    display: block;
    position: fixed;
    inset: 0;
    border: none;
    background: #101e3540;
    z-index: 9;
  }
  .layout-content {
    padding: 14px;
  }
}
</style>
