import test from 'node:test'
import assert from 'node:assert/strict'
import { buildNavigation, isBranch, modulePageKey } from '../nav.ts'

const registered = (component: string) => component !== 'crm/unknown/index'

test('modulePageKey maps business page files to component keys', () => {
  assert.equal(modulePageKey('/src/modules/crm/views/customer/index.vue'), 'crm/customer/index')
  assert.equal(modulePageKey('/src/modules/crm/views/report/sales/Detail.vue'), 'crm/report/sales/Detail')
  assert.equal(modulePageKey('/src/modules/crm/components/Picker.vue'), null)
})

test('buildNavigation keeps the existing two-level layout', () => {
  const { groups, pages } = buildNavigation([
    { id: 1, name: '工作台', path: '/dashboard', component: 'dashboard/index', visible: true },
    { id: 100, name: '系统管理', path: '/system', component: '', children: [{ id: 101, name: '用户管理', path: '/system/user', component: 'system/user/index' }] },
    { id: 300, name: '空目录', path: '/empty', component: '' },
  ], registered)
  assert.deepEqual(groups.map(g => [g.key, g.single ?? false, g.items.map(i => i.path)]), [['dashboard', true, ['/dashboard']], ['group-100', false, ['/system/user']]])
  assert.deepEqual(pages.map(p => [p.name, p.crumbs]), [['dashboard', []], ['system-user', ['系统管理']]])
})

test('buildNavigation nests deeper directories and flattens items', () => {
  const { groups, pages } = buildNavigation([
    { id: 1, name: '客户中心', path: '/crm', children: [
      { id: 2, name: '报表', path: '/crm/report', children: [{ id: 3, name: '销售报表', path: '/crm/report/sales', component: 'crm/report/sales' }] },
      { id: 4, name: '客户', path: '/crm/customer', component: 'crm/customer/index' },
    ] },
  ], registered)
  const [branch, leaf] = groups[0].nodes
  assert.ok(isBranch(branch) && branch.children.length === 1)
  assert.ok(!isBranch(leaf))
  assert.deepEqual(groups[0].items.map(i => i.key), ['crm-report-sales', 'crm-customer'])
  assert.deepEqual(pages[0].crumbs, ['客户中心', '报表'])
})

test('hidden and parameterized pages register routes and highlight their list page', () => {
  const { groups, pages } = buildNavigation([
    { id: 1, name: '客户中心', path: '/crm', children: [
      { id: 2, name: '客户', path: '/crm/customer', component: 'crm/customer/index', children: [
        { id: 3, name: '客户详情', path: '/crm/customer/:id', component: 'crm/customer/detail', visible: true },
        { id: 4, name: '客户导入', path: '/crm/customer-import', component: 'crm/customer/import', visible: false },
      ] },
    ] },
    { id: 9, name: '隐藏目录', path: '/hidden', visible: false, children: [{ id: 10, name: '内页', path: '/hidden/page', component: 'hidden/page' }] },
  ], registered)
  assert.deepEqual(groups.map(g => g.items.map(i => i.path)), [['/crm/customer']])
  assert.deepEqual(pages.map(p => [p.path, p.navKey]), [
    ['/crm/customer', 'crm-customer'],
    ['/crm/customer/:id', 'crm-customer'],
    ['/crm/customer-import', 'crm-customer'],
    ['/hidden/page', 'hidden-page'],
  ])
  assert.deepEqual(pages[1].crumbs, ['客户中心', '客户'])
})

test('unregistered components are reported and left out', () => {
  const { groups, pages, missing } = buildNavigation([{ id: 1, name: '未知', path: '/crm/unknown', component: 'crm/unknown/index' }], registered)
  assert.deepEqual([groups, pages, missing], [[], [], ['crm/unknown/index']])
})
