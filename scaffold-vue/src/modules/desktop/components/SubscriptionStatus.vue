<script setup lang="ts">
import { computed } from 'vue'
import Icon from '@/components/Icon.vue'
import type { SubscriptionView } from '../api'
import { subscriptionFacts } from '../utils/format'

/* 订阅的概况：节点数、流量、到期时间，以及需要处理的问题 */
const props = defineProps<{ view: SubscriptionView }>()
const facts = computed(() => subscriptionFacts(props.view))
</script>

<template>
  <div class="desk-sub">
    <p v-if="view.problem" class="desk-note is-danger"><Icon name="alert" :size="14" /><span>{{ view.problem }}</span></p>
    <dl><div v-for="item in facts" :key="item.label"><dt>{{ item.label }}</dt><dd class="tnum">{{ item.value }}</dd></div></dl>
  </div>
</template>
