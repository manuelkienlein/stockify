import assert from 'node:assert/strict'
import test from 'node:test'
import {
  authReturnPath,
  isAdminPage,
  isSettingsPage,
  settingsNavigation,
} from '../app/features/auth/utils/auth-navigation.ts'
import type { AccessToken } from '../app/shared/api/generated/stockify'
import { keyExpiry, keyLifetimes, keyList, keyRole } from '../app/features/auth/utils/api-keys.ts'

test('settings separate personal pages and administration, including direct links', () => {
  const personal = settingsNavigation('USER').flatMap((group) => group.items.map((item) => item.path))
  assert.deepEqual(personal, ['/settings/account', '/settings/portfolios', '/settings/api-keys'])
  assert.ok(personal.every((path) => isSettingsPage(path) && !isAdminPage(path)))
  assert.deepEqual(settingsNavigation(), settingsNavigation('USER'))

  const admin = settingsNavigation('ADMIN').flatMap((group) => group.items.map((item) => item.path))
  assert.ok(admin.every(isSettingsPage))
  assert.deepEqual(
    admin.filter((path) => !isAdminPage(path)),
    personal,
  )
  for (const path of [
    '/admin/instruments',
    '/admin/import-export',
    '/admin/users',
    '/admin/data-sync',
    '/admin/market-data',
    '/admin/instrument-mappings',
  ]) {
    assert.ok(admin.includes(path))
  }
  assert.ok(isAdminPage('/ADMIN/instruments/acme/edit'))
  assert.ok(isSettingsPage('/settings/account?from=portfolio'))
  assert.equal(isSettingsPage('/settings-other'), false)
  assert.equal(isSettingsPage('/portfolio/positions?redirect=/admin/instruments'), false)
  assert.equal(authReturnPath('/settings/api-keys'), '/settings/api-keys')
})

test('new keys only receive admin rights when an administrator explicitly requests them', () => {
  assert.equal(keyRole('USER', false), 'USER')
  assert.equal(keyRole('USER', true), 'USER')
  assert.equal(keyRole(undefined, true), 'USER')
  assert.equal(keyRole('ADMIN', false), 'USER')
  assert.equal(keyRole('ADMIN', true), 'ADMIN')
})

test('expired keys stay visible at the expiry boundary, filters and search use names and public IDs', () => {
  const expiry = '2026-03-01T10:00:00Z'
  const first: AccessToken = {
    id: 'aabbccdd',
    name: 'Berichte',
    createdAt: '2026-02-01T10:00:00Z',
    expiresAt: expiry,
    role: 'USER',
  }
  const keys = [first, { ...first, id: 'eeff0011', name: 'Abgleich', expiresAt: '2026-03-02T10:00:00Z' }]
  const now = Date.parse(expiry)
  assert.equal(keyList(keys, now - 1, 'active', '').visible.length, 2)
  const list = keyList(keys, now, 'all', '')
  assert.deepEqual(list.counts, { all: 2, active: 1, expired: 1 })
  assert.deepEqual(
    list.visible.map((row) => row.expired),
    [true, false],
  )
  assert.equal(keyList(keys, now, 'expired', ' BERICHT ').visible[0]?.key, first)
  assert.equal(keyList(keys, now, 'all', 'AABB').visible[0]?.key, first)
  assert.equal(keyList(keys, now, 'active', 'aabb').visible.length, 0)
})

test('lifetime dropdown includes calendar years and unlimited keys stay active', () => {
  assert.deepEqual(
    keyLifetimes.map(({ label, value }) => [label, value]),
    [
      ['7 Tage', 'P7D'],
      ['30 Tage', 'P30D'],
      ['90 Tage', 'P90D'],
      ['1 Jahr', 'P1Y'],
      ['3 Jahre', 'P3Y'],
      ['5 Jahre', 'P5Y'],
      ['Unbegrenzt', 'UNLIMITED'],
    ],
  )
  const key: AccessToken = {
    id: '00112233',
    name: 'Dienst',
    role: 'USER',
    createdAt: '2026-01-03T08:30:00Z',
    expiresAt: null,
  }
  const now = Date.parse('2050-01-03T08:30:00Z')
  assert.equal(keyExpiry(key), Infinity)
  assert.deepEqual(keyList([key], now, 'active', '').visible, [{ key, expired: false }])
  assert.equal(keyList([key], now, 'expired', '').visible.length, 0)
})
