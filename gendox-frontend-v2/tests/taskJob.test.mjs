import test from 'node:test'
import assert from 'node:assert/strict'
import { jobQuery, followedJob } from '../src/components/tasks/taskJob.js'

for (const status of ['STOPPED', 'FAILED']) {
  test(`an interrupted ${status} execution follows its instance until the next execution`, () => {
    const original = { jobExecutionId: 10, jobInstanceId: 5, status, resumeRequested: true }
    const waiting = followedJob(original)
    assert.equal(waiting.status, 'RESUMING')
    assert.deepEqual(jobQuery(waiting.id, waiting.job), { jobInstanceId: 5 })
    const resumed = followedJob({ ...original, status: 'STARTED', jobExecutionId: 12, resumeRequested: false })
    assert.equal(resumed.id, 12)
    assert.equal(resumed.status, 'STARTED')
  })
}

test('normal completion, user cancellation and processing errors finish polling', () => {
  for (const status of ['COMPLETED', 'STOPPED', 'FAILED']) {
    assert.equal(followedJob({ status, resumeRequested: false }), null)
  }
  assert.equal(followedJob({ status: 'COMPLETED', resumeRequested: true }), null)
  assert.deepEqual(jobQuery(10), { jobExecutionIdsIn: [10] })
})
