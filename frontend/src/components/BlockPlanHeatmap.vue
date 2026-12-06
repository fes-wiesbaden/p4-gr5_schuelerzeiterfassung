<script setup lang="ts">
import { computed } from 'vue'
import Card from 'primevue/card'
import vTooltip from 'primevue/tooltip'

import type { BlockPlan } from '@/api/planning'
import { formatDate, toCalendarDate, toIsoDate } from '@/dateTime'

const { plan } = defineProps<{ plan: BlockPlan }>()
const weekdays = ['Mo', 'Di', 'Mi', 'Do', 'Fr']
const monthFormat = new Intl.DateTimeFormat('de-DE', { month: 'short' })

const calendar = computed(() => {
  const start = toCalendarDate(plan.startsOn)
  const end = toCalendarDate(plan.endsOn)
  const totals = { unterricht: 0, betrieb: 0 }
  const months: { key: string; label: string; column: number }[] = []
  const days: {
    date: string
    position: string
    kind: 'unterricht' | 'betrieb' | 'ausserhalb'
    tooltip?: string
  }[] = []
  if (!start || !end) return { months, days, totals }

  start.setMonth(start.getMonth() - 1, 1)
  end.setMonth(end.getMonth() + 2, 1)
  let column = 2
  // ponytail: wenige Blöcke pro Plan, daher direkte Suche pro Werktag
  for (const date = start; date < end; date.setDate(date.getDate() + 1)) {
    const weekday = date.getDay()
    if (weekday === 0 || weekday === 6) continue
    const iso = toIsoDate(date)
    const block = plan.blocks.find(
      (block) => block.startsOn <= iso && iso <= block.endsOn
    )
    const kind = block
      ? 'unterricht'
      : plan.startsOn <= iso && iso <= plan.endsOn
        ? 'betrieb'
        : 'ausserhalb'
    if (kind !== 'ausserhalb') totals[kind]++

    if (weekday === 1 && days.length) column++

    const month = iso.slice(0, 7)
    if (months.at(-1)?.key !== month) {
      months.push({
        key: month,
        label:
          monthFormat.format(date) +
          (date.getMonth() === 0 || !months.length
            ? ` ${date.getFullYear()}`
            : ''),
        column
      })
    }

    days.push({
      date: iso,
      position: `${weekday + 1} / ${column}`,
      kind,
      tooltip: block
        ? `${formatDate(block.startsOn)} – ${formatDate(block.endsOn)}`
        : undefined
    })
  }
  return { months, days, totals }
})
</script>

<template>
  <Card class="block-heatmap">
    <template #content>
      <div
        class="block-heatmap__scroll"
        role="region"
        aria-label="Blockkalender von Montag bis Freitag"
        tabindex="0"
      >
        <div class="block-heatmap__grid" aria-hidden="true">
          <span
            v-for="month in calendar.months"
            :key="month.key"
            :style="{ gridArea: `1 / ${month.column} / 2 / span 3` }"
          >
            {{ month.label }}
          </span>
          <span
            v-for="(weekday, index) in weekdays"
            :key="weekday"
            :style="{ gridArea: `${index + 2} / 1` }"
          >
            {{ weekday }}
          </span>
          <span
            v-for="day in calendar.days"
            :key="day.date"
            v-tooltip.top="day.tooltip"
            class="block-heatmap__cell"
            :class="day.kind"
            :data-date="day.date"
            :style="{ gridArea: day.position }"
          />
        </div>
      </div>
      <ul class="block-heatmap__legend">
        <li>
          <span class="block-heatmap__cell unterricht" /> Unterrichtsblock
        </li>
        <li><span class="block-heatmap__cell betrieb" /> Betrieb</li>
        <li>
          <span class="block-heatmap__cell ausserhalb" /> Außerhalb des
          Blockplans
        </li>
      </ul>
      <p class="block-heatmap__totals">
        Im Blockplan insgesamt
        <strong>{{ calendar.totals.unterricht }}</strong> Unterrichtstage ·
        <strong>{{ calendar.totals.betrieb }}</strong> Betriebstage
      </p>
    </template>
  </Card>
</template>

<style scoped>
.block-heatmap {
  --p-card-shadow: none;
  --p-card-body-padding: 12px;
  width: fit-content;
  max-width: 100%;
  border: 1px solid var(--line);
  color: var(--muted);
  font-size: 0.75rem;
}

.block-heatmap__scroll {
  overflow-x: auto;
  padding-bottom: 4px;
}

.block-heatmap__grid {
  display: grid;
  width: max-content;
  grid-template-columns: 2rem;
  grid-auto-columns: 14px;
  grid-template-rows: auto repeat(5, 14px);
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}

.block-heatmap__cell {
  display: inline-block;
  width: 14px;
  height: 14px;
  border-radius: 3px;
}

.unterricht {
  background: var(--accent-ink);
}

.betrieb {
  background: var(--accent-soft);
}

.ausserhalb {
  border: 1px solid var(--line);
  background: var(--surface);
}

.block-heatmap__legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.block-heatmap__legend li {
  display: flex;
  align-items: center;
  gap: 6px;
}

.block-heatmap__totals {
  margin: 8px 0 0;
  color: var(--ink);
}
</style>
