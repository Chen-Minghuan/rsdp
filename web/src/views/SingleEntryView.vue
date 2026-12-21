<script setup lang="ts">
import { useRoute } from 'vue-router'
import { useUserStore } from '@/stores/user'
import SingleEditor from '@/components/product/SingleEditor.vue'
const route = useRoute()
const user = useUserStore()
</script>
<template>
  <single-editor v-if="user.userInfo?.userId" :key="user.userInfo.userId + '|' + route.fullPath" />
</template>
