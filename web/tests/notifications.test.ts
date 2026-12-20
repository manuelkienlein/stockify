import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { notificationStyle, notificationTypes } from '../app/features/notifications/utils/types.ts'
import type { NotificationType } from '../app/shared/api/generated/stockify.ts'

test('every API notification type is available in the composer and inbox', () => {
  const spec = JSON.parse(
    readFileSync(new URL('../../core/src/main/resources/META-INF/openapi.json', import.meta.url), 'utf8'),
  )
  assert.deepEqual(Object.keys(notificationTypes).sort(), spec.components.schemas.NotificationType.enum.sort())
  assert.equal(notificationStyle('PRICE_ALERT').label, 'Kursalarm')
})

test('an older web client can still display messages with a newly added type', () => {
  assert.deepEqual(notificationStyle('NEW_KIND' as NotificationType), notificationTypes.MESSAGE)
})
