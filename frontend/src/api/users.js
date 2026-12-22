import { api } from './client.js'

function compactParams(params) {
  const result = {}
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') {
      result[key] = value
    }
  }
  return result
}

export async function updateProfile({ fullName }) {
  const { data } = await api.put('/users/me', { fullName })
  return data
}

export async function changePassword({ currentPassword, newPassword }) {
  await api.put('/users/me/password', { currentPassword, newPassword })
}

export async function updateSigningKey({ publicKeyPem }) {
  const { data } = await api.put('/users/me/signing-key', { publicKeyPem })
  return data
}

export async function lookupUsers({ q, role } = {}) {
  const params = {}
  if (q) params.q = q
  if (role) params.role = role
  const { data } = await api.get('/users/lookup', { params })
  return data
}

export async function listUsers({ q, role, status, page = 0, size = 20 } = {}) {
  const { data } = await api.get('/users', {
    params: compactParams({ q, role, status, page, size }),
  })
  return data
}

export async function inviteUser({ email, fullName, role, departmentId, badgeId }) {
  const { data } = await api.post('/users/invite', {
    email,
    fullName,
    role,
    departmentId,
    badgeId,
  })
  return data
}

export async function patchUser(userId, { role, status, departmentId, clearDepartment }) {
  const { data } = await api.patch(`/users/${encodeURIComponent(userId)}`, {
    role,
    status,
    departmentId,
    clearDepartment,
  })
  return data
}

export async function removeUserInvite(userId) {
  await api.delete(`/users/${encodeURIComponent(userId)}/invite`)
}

export async function resendUserInvite(userId) {
  const { data } = await api.post(`/users/${encodeURIComponent(userId)}/resend-invite`)
  return data
}

export async function removeUser(userId) {
  await api.delete(`/users/${encodeURIComponent(userId)}`)
}

export async function listDepartments() {
  const { data } = await api.get('/departments')
  return data
}

export async function createDepartment({ name }) {
  const { data } = await api.post('/departments', { name })
  return data
}

export async function deleteDepartment(departmentId) {
  await api.delete(`/departments/${encodeURIComponent(departmentId)}`)
}

export async function listRolePermissions() {
  const { data } = await api.get('/roles/permissions')
  return data
}

export async function updateRolePermissions(role, permissions) {
  const { data } = await api.put(`/roles/permissions/${encodeURIComponent(role)}`, permissions)
  return data
}
