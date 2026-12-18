import test from 'node:test'
import assert from 'node:assert/strict'
import { scheduleCron, describeSchedule } from '../src/components/agent/schedule.js'

test('the morning template and midnight keep UTC even across daylight saving', () => {
  assert.equal(scheduleCron('weekdays', '06:00'), '0 0 6 * * MON-FRI')
  assert.equal(describeSchedule('0 0 6 * * MON-FRI'), 'Weekdays at 06:00 UTC')
  assert.equal(scheduleCron('daily', '00:05'), '0 5 0 * * *')
  assert.equal(describeSchedule('0 5 0 * * *'), 'Daily at 00:05 UTC')
})

test('custom and on-demand schedules preserve their trigger', () => {
  assert.equal(scheduleCron('custom', '', ' 0 0 7 1 * * '), '0 0 7 1 * *')
  assert.equal(describeSchedule('0 0 7 1 * *'), '0 0 7 1 * * UTC')
  assert.equal(scheduleCron('event', '06:00'), null)
  assert.equal(describeSchedule(null), 'On demand')
})
