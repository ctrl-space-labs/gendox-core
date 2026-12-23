import test from 'node:test'
import assert from 'node:assert/strict'
import { updateAction } from '../src/utils/clientTools/desktopUpdates.js'

test('only automatic downloads offer the restart notification', () => {
  assert.equal(updateAction({ automatic: true, phase: 'ready' }), 'restart')
  assert.equal(updateAction({ automatic: true, phase: 'available' }), null)
  assert.equal(updateAction({ automatic: false, phase: 'ready' }), null)
})

test('manual updates offer the download icon and disable repeat clicks while working', () => {
  assert.equal(updateAction({ automatic: false, phase: 'available' }), 'download')
  for (const phase of ['downloading', 'installing']) {
    assert.equal(updateAction({ automatic: false, phase }), 'busy')
    assert.equal(updateAction({ automatic: true, phase }), null)
  }
  for (const state of [null, {phase: 'checking'}, {phase: 'idle'}, {phase: 'error'}]) {
    assert.equal(updateAction(state), null)
  }
})
