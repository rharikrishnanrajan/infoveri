import { useMemo, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Building2,
  Lock,
  Mail,
  Plus,
  Search,
  ShieldCheck,
  Trash2,
  User,
  UserMinus,
  Users,
} from 'lucide-react'
import {
  createDepartment,
  deleteDepartment,
  inviteUser,
  listDepartments,
  listRolePermissions,
  listUsers,
  patchUser,
  removeUser,
  removeUserInvite,
  resendUserInvite,
  updateRolePermissions,
} from '../../api/users.js'
import { toApiError } from '../../api/errors.js'
import { Button } from '../../components/Button.jsx'
import { Card } from '../../components/Card.jsx'
import { ConfirmDialog } from '../../components/ConfirmDialog.jsx'
import { EmptyState } from '../../components/EmptyState.jsx'
import { Input } from '../../components/Input.jsx'
import { Modal } from '../../components/Modal.jsx'
import { PageHeader } from '../../components/PageHeader.jsx'
import { Select } from '../../components/Select.jsx'
import { StatusPill } from '../../components/StatusPill.jsx'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '../../components/Tabs.jsx'
import { useAuth } from '../../hooks/useAuth.js'
import { usePermissions } from '../../hooks/usePermissions.js'
import { useToast } from '../../hooks/useToast.js'

const ROLES = [
  { value: 'ADMIN', label: 'Admin', desc: 'Full system access (all permissions locked)' },
  { value: 'INVESTIGATING_OFFICER', label: 'Investigating Officer', desc: 'Creates and manages cases' },
  { value: 'PROSECUTOR', label: 'Prosecutor', desc: 'Approves and reviews documents' },
  { value: 'COURT_CLERK', label: 'Court Clerk', desc: 'Manages case filings' },
  { value: 'FORENSIC_ANALYST', label: 'Forensic Analyst', desc: 'Analyzes evidence' },
  { value: 'AUDITOR', label: 'Auditor', desc: 'Read-only audit access' },
]

const ROLE_LABELS = Object.fromEntries(ROLES.map((r) => [r.value, r.label]))

const PERMISSION_DEFINITIONS = [
  {
    key: 'canCreateCase',
    label: 'Create cases',
    desc: 'Open new cases and act as lead officer',
  },
  {
    key: 'canApprove',
    label: 'Approve documents',
    desc: 'Review and approve or reject document submissions',
  },
  {
    key: 'canViewAudit',
    label: 'View audit log',
    desc: 'Inspect hash-chained audit trail and verify integrity',
  },
  {
    key: 'canViewReports',
    label: 'View reports',
    desc: 'Export audit CSV and compliance reports',
  },
  {
    key: 'canManageUsers',
    label: 'Manage users',
    desc: 'Invite users, revoke pending invites, assign roles and status',
  },
  {
    key: 'canManageDepartments',
    label: 'Manage departments',
    desc: 'Create and remove organizational departments',
  },
  {
    key: 'canManageRetention',
    label: 'Manage retention',
    desc: 'Create and edit document retention policies',
  },
  {
    key: 'globalReadAccess',
    label: 'Global read access',
    desc: 'Read all cases and SECRET documents without case membership',
  },
]

const STATUSES = ['ACTIVE', 'DISABLED', 'INVITED']

export default function UsersPage() {
  const { user: currentUser, refreshUser } = useAuth()
  const permissions = usePermissions()
  const toast = useToast()
  const queryClient = useQueryClient()

  const [activeTab, setActiveTab] = useState('users')
  const [searchQuery, setSearchQuery] = useState('')
  const [inviteOpen, setInviteOpen] = useState(false)
  const [inviteTargetToRemove, setInviteTargetToRemove] = useState(null)
  const [userTargetToRemove, setUserTargetToRemove] = useState(null)
  const [departmentToRemove, setDepartmentToRemove] = useState(null)
  const [newDepartmentName, setNewDepartmentName] = useState('')
  const [formData, setFormData] = useState({
    email: '',
    fullName: '',
    role: 'INVESTIGATING_OFFICER',
    departmentId: '',
    badgeId: '',
  })

  const {
    data: users = [],
    isLoading: usersLoading,
    refetch: refetchUsers,
  } = useQuery({
    queryKey: ['users'],
    queryFn: () => listUsers({ size: 100 }).then((r) => r.content ?? []),
  })

  const {
    data: departments = [],
    isLoading: departmentsLoading,
    refetch: refetchDepartments,
  } = useQuery({
    queryKey: ['departments'],
    queryFn: () => listDepartments(),
  })

  const {
    data: rolePermissionsList = [],
    isLoading: rolesLoading,
    refetch: refetchRolePermissions,
  } = useQuery({
    queryKey: ['role-permissions'],
    queryFn: () => listRolePermissions(),
    enabled: Boolean(permissions.canManageRoles),
  })

  const filteredUsers = useMemo(() => {
    const q = searchQuery.trim().toLowerCase()
    if (!q) return users
    return users.filter(
      (u) =>
        u.fullName?.toLowerCase().includes(q) ||
        u.email?.toLowerCase().includes(q) ||
        u.badgeId?.toLowerCase().includes(q) ||
        u.department?.toLowerCase().includes(q),
    )
  }, [users, searchQuery])

  const inviteMutation = useMutation({
    mutationFn: () =>
      inviteUser({
        email: formData.email.trim(),
        fullName: formData.fullName.trim(),
        role: formData.role,
        departmentId: formData.departmentId || null,
        badgeId: formData.badgeId.trim() || null,
      }),
    onSuccess: () => {
      setInviteOpen(false)
      setFormData({
        email: '',
        fullName: '',
        role: 'INVESTIGATING_OFFICER',
        departmentId: '',
        badgeId: '',
      })
      refetchUsers()
      toast.success({
        title: 'Invitation sent',
        description: 'The user has been invited and the action was recorded in the audit log.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to invite user',
        description: toApiError(err).message,
      })
    },
  })

  const patchMutation = useMutation({
    mutationFn: ({ id, role, status, departmentId, clearDepartment }) =>
      patchUser(id, { role, status, departmentId, clearDepartment }),
    onSuccess: (_, variables) => {
      refetchUsers()
      if (variables.id === currentUser?.id) {
        refreshUser().catch(() => {})
      }
      toast.success({
        title: 'User updated',
        description: 'Account changes have been saved and audited.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to update user',
        description: toApiError(err).message,
      })
    },
  })

  const removeInviteMutation = useMutation({
    mutationFn: (userId) => removeUserInvite(userId),
    onSuccess: () => {
      setInviteTargetToRemove(null)
      refetchUsers()
      toast.success({
        title: 'Invite removed',
        description: 'Pending invitation revoked and logged in the audit trail.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to remove invite',
        description: toApiError(err).message,
      })
    },
  })

  const resendInviteMutation = useMutation({
    mutationFn: (userId) => resendUserInvite(userId),
    onSuccess: (data) => {
      if (data?.emailDelivery === 'failed') {
        toast.warning({
          title: 'Email delivery failed',
          description: 'The invite token was refreshed, but SMTP delivery failed. Check backend mail settings.',
        })
      } else {
        toast.success({
          title: 'Invite re-sent',
          description: 'A fresh invitation link was sent via email and recorded in the audit log.',
        })
      }
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to resend invite',
        description: toApiError(err).message,
      })
    },
  })

  const removeUserMutation = useMutation({
    mutationFn: (userId) => removeUser(userId),
    onSuccess: () => {
      setUserTargetToRemove(null)
      refetchUsers()
      toast.success({
        title: 'User removed',
        description: 'Disabled account removed and recorded in the audit log.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to remove user',
        description: toApiError(err).message,
      })
    },
  })

  const createDepartmentMutation = useMutation({
    mutationFn: (name) => createDepartment({ name }),
    onSuccess: () => {
      setNewDepartmentName('')
      refetchDepartments()
      toast.success({
        title: 'Department created',
        description: 'Department added and recorded in the audit log.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to create department',
        description: toApiError(err).message,
      })
    },
  })

  const deleteDepartmentMutation = useMutation({
    mutationFn: (departmentId) => deleteDepartment(departmentId),
    onSuccess: () => {
      setDepartmentToRemove(null)
      refetchDepartments()
      refetchUsers()
      toast.success({
        title: 'Department removed',
        description: 'Department deleted, assigned users unassigned, and action audited.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to remove department',
        description: toApiError(err).message,
      })
    },
  })

  const updateRolePermissionMutation = useMutation({
    mutationFn: ({ role, payload }) => updateRolePermissions(role, payload),
    onSuccess: () => {
      refetchRolePermissions()
      queryClient.invalidateQueries({ queryKey: ['role-permissions'] })
      toast.success({
        title: 'Role permissions updated',
        description: 'IAM policy saved and recorded in the audit log.',
      })
    },
    onError: (err) => {
      toast.error({
        title: 'Unable to update role permissions',
        description: toApiError(err).message,
      })
    },
  })

  if (usersLoading || departmentsLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <div className="flex flex-col items-center gap-3">
          <div className="h-8 w-24 rounded-full bg-surface-hover animate-pulse" />
          <p className="text-small text-text-muted">Loading IAM console…</p>
        </div>
      </div>
    )
  }

  return (
    <div className="flex min-h-screen flex-col">
      <PageHeader
        title="IAM: Users, Roles & Departments"
        subtitle="Manage user accounts, pending invitations, departments, and role-based access policies."
        actions={
          <Button onClick={() => setInviteOpen(true)}>
            <Plus className="size-4" aria-hidden="true" />
            Invite user
          </Button>
        }
      />

      <div className="mx-auto w-full max-w-6xl px-4 py-6 md:px-10 md:py-8">
        <Tabs value={activeTab} onValueChange={setActiveTab}>
          <TabsList aria-label="IAM management sections">
            <TabsTrigger value="users">
              <Users className="size-4 mr-2" aria-hidden="true" />
              Users ({users.length})
            </TabsTrigger>
            {permissions.canManageRoles && (
              <TabsTrigger value="roles">
                <ShieldCheck className="size-4 mr-2" aria-hidden="true" />
                IAM Role Permissions
              </TabsTrigger>
            )}
            {permissions.canManageDepartments && (
              <TabsTrigger value="departments">
                <Building2 className="size-4 mr-2" aria-hidden="true" />
                Departments ({departments.length})
              </TabsTrigger>
            )}
          </TabsList>

          <TabsContent value="users">
            <Card
              title="Users"
              subtitle="Assign roles, departments, account status, or revoke pending invitations."
              actions={
                <div className="relative w-full sm:w-64">
                  <Search
                    className="pointer-events-none absolute left-3 top-1/2 z-10 size-4 -translate-y-1/2 text-text-muted"
                    aria-hidden="true"
                  />
                  <Input
                    type="search"
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder="Filter users…"
                    aria-label="Filter users"
                    className="min-h-10 pl-9"
                  />
                </div>
              }
            >
              {filteredUsers.length === 0 ? (
                <EmptyState
                  icon={User}
                  title="No matching users"
                  description="Invite a user or clear your search filter."
                />
              ) : (
                <div className="divide-y divide-divider">
                  {filteredUsers.map((u) => {
                    const isSelf = u.id === currentUser?.id
                    const isInvited = u.status === 'INVITED'

                    return (
                      <div key={u.id} className="py-4 first:pt-0 last:pb-0">
                        <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-3">
                              <div className="shrink-0 rounded-full bg-surface-nav p-2">
                                <User className="size-5 text-cyan" aria-hidden="true" />
                              </div>
                              <div className="min-w-0">
                                <div className="flex flex-wrap items-center gap-2">
                                  <p className="text-body font-medium text-text truncate">{u.fullName}</p>
                                  {isSelf && (
                                    <span className="rounded-full bg-surface-nav px-2 py-0.5 text-tag text-cyan">
                                      You
                                    </span>
                                  )}
                                  <StatusPill status={u.status} />
                                </div>
                                <p className="text-small text-text-muted truncate">{u.email}</p>
                              </div>
                            </div>
                            <div className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-small text-text-muted">
                              <span>Department: {u.department ?? 'No department'}</span>
                              {u.badgeId ? <span>Badge: {u.badgeId}</span> : null}
                            </div>
                          </div>

                          <div className="flex flex-wrap items-center gap-2">
                            <Select
                              aria-label={`Role for ${u.fullName}`}
                              value={u.role}
                              disabled={isSelf || patchMutation.isPending}
                              onChange={(e) =>
                                patchMutation.mutate({
                                  id: u.id,
                                  role: e.target.value,
                                  status: u.status,
                                })
                              }
                              className="w-44"
                            >
                              {ROLES.map((r) => (
                                <option key={r.value} value={r.value}>
                                  {r.label}
                                </option>
                              ))}
                            </Select>

                            <Select
                              aria-label={`Department for ${u.fullName}`}
                              value={u.departmentId ?? ''}
                              disabled={patchMutation.isPending}
                              onChange={(e) => {
                                const nextDeptId = e.target.value
                                patchMutation.mutate({
                                  id: u.id,
                                  departmentId: nextDeptId || null,
                                  clearDepartment: !nextDeptId,
                                })
                              }}
                              className="w-44"
                            >
                              <option value="">No department</option>
                              {departments.map((dept) => (
                                <option key={dept.id} value={dept.id}>
                                  {dept.name}
                                </option>
                              ))}
                            </Select>

                            <Select
                              aria-label={`Status for ${u.fullName}`}
                              value={u.status}
                              disabled={isSelf || patchMutation.isPending}
                              onChange={(e) =>
                                patchMutation.mutate({
                                  id: u.id,
                                  role: u.role,
                                  status: e.target.value,
                                })
                              }
                              className="w-32"
                            >
                              {STATUSES.map((s) => (
                                <option key={s} value={s} disabled={s === 'INVITED' && !isInvited}>
                                  {s}
                                </option>
                              ))}
                            </Select>

                            {isInvited && (
                              <>
                                <Button
                                  type="button"
                                  variant="secondary"
                                  size="sm"
                                  loading={resendInviteMutation.isPending}
                                  onClick={() => resendInviteMutation.mutate(u.id)}
                                >
                                  <Mail className="size-4" aria-hidden="true" />
                                  Resend invite
                                </Button>
                                <Button
                                  type="button"
                                  variant="destructive"
                                  size="sm"
                                  onClick={() => setInviteTargetToRemove(u)}
                                >
                                  <UserMinus className="size-4" aria-hidden="true" />
                                  Remove invite
                                </Button>
                              </>
                            )}
                            {!isSelf && u.status === 'DISABLED' && (
                              <Button
                                type="button"
                                variant="destructive"
                                size="sm"
                                onClick={() => setUserTargetToRemove(u)}
                              >
                                <Trash2 className="size-4" aria-hidden="true" />
                                Remove
                              </Button>
                            )}
                          </div>
                        </div>
                      </div>
                    )
                  })}
                </div>
              )}
            </Card>
          </TabsContent>

          {permissions.canManageRoles && (
            <TabsContent value="roles">
              <Card
                title="IAM Role Access Matrix"
                subtitle="Admin always retains full system access. Toggle permissions for other roles below; every change is audit-logged."
              >
                {rolesLoading ? (
                  <p className="text-small text-text-muted">Loading role permissions…</p>
                ) : (
                  <div className="space-y-4">
                    {rolePermissionsList.map((rp) => {
                      const isLocked = rp.locked || rp.role === 'ADMIN'
                      const roleMeta = ROLES.find((r) => r.value === rp.role)

                      return (
                        <div
                          key={rp.role}
                          className="rounded-card border border-border bg-surface-nav/60 p-4"
                        >
                          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-divider pb-3">
                            <div>
                              <div className="flex items-center gap-2">
                                <ShieldCheck className="size-4 text-cyan shrink-0" aria-hidden="true" />
                                <h3 className="text-body font-semibold text-text">
                                  {ROLE_LABELS[rp.role] ?? rp.role}
                                </h3>
                                {isLocked && (
                                  <span className="inline-flex items-center gap-1 rounded-full border border-cyan/30 bg-cyan/10 px-2.5 py-0.5 text-tag text-cyan">
                                    <Lock className="size-3" aria-hidden="true" />
                                    Full access (locked)
                                  </span>
                                )}
                              </div>
                              {roleMeta?.desc ? (
                                <p className="mt-0.5 text-small text-text-muted">{roleMeta.desc}</p>
                              ) : null}
                            </div>
                          </div>

                          <div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
                            {PERMISSION_DEFINITIONS.map((perm) => {
                              const checked = Boolean(rp[perm.key])
                              const inputId = `perm-${rp.role}-${perm.key}`

                              return (
                                <label
                                  key={perm.key}
                                  htmlFor={inputId}
                                  className="flex items-start justify-between gap-3 rounded-control border border-border-input bg-surface-top/60 p-3 transition-colors hover:bg-surface-hover"
                                >
                                  <div className="min-w-0">
                                    <span className="block text-small font-medium text-text">
                                      {perm.label}
                                    </span>
                                    <span className="mt-0.5 block text-tag text-text-muted">
                                      {perm.desc}
                                    </span>
                                  </div>
                                  <input
                                    id={inputId}
                                    type="checkbox"
                                    role="switch"
                                    aria-checked={checked}
                                    checked={checked}
                                    disabled={isLocked || updateRolePermissionMutation.isPending}
                                    onChange={(e) =>
                                      updateRolePermissionMutation.mutate({
                                        role: rp.role,
                                        payload: { [perm.key]: e.target.checked },
                                      })
                                    }
                                    className={`mt-0.5 h-5 w-5 shrink-0 accent-cyan ${
                                      isLocked || updateRolePermissionMutation.isPending
                                        ? 'cursor-not-allowed opacity-60'
                                        : 'cursor-pointer'
                                    }`}
                                  />
                                </label>
                              )
                            })}
                          </div>
                        </div>
                      )
                    })}
                  </div>
                )}
              </Card>
            </TabsContent>
          )}

          {permissions.canManageDepartments && (
            <TabsContent value="departments">
              <div className="grid gap-6 lg:grid-cols-12">
                <div className="lg:col-span-5">
                  <Card
                    title="Add department"
                    subtitle="Create a department to organize users."
                  >
                    <form
                      onSubmit={(e) => {
                        e.preventDefault()
                        if (!newDepartmentName.trim()) return
                        createDepartmentMutation.mutate(newDepartmentName.trim())
                      }}
                      className="space-y-4"
                    >
                      <Input
                        label="Department name"
                        value={newDepartmentName}
                        onChange={(e) => setNewDepartmentName(e.target.value)}
                        placeholder="e.g. Cyber Forensics Unit"
                        required
                      />
                      <Button
                        type="submit"
                        loading={createDepartmentMutation.isPending}
                        disabled={!newDepartmentName.trim()}
                      >
                        <Plus className="size-4" aria-hidden="true" />
                        Add department
                      </Button>
                    </form>
                  </Card>
                </div>

                <div className="lg:col-span-7">
                  <Card
                    title="Departments"
                    subtitle="Removing a department unassigns its members and records the change in the audit log."
                  >
                    {departments.length === 0 ? (
                      <EmptyState
                        icon={Building2}
                        title="No departments yet"
                        description="Add a department on the left to start organizing users."
                      />
                    ) : (
                      <div className="divide-y divide-divider">
                        {departments.map((dept) => {
                          const memberCount = users.filter((u) => u.departmentId === dept.id).length
                          return (
                            <div
                              key={dept.id}
                              className="flex items-center justify-between gap-3 py-3 first:pt-0 last:pb-0"
                            >
                              <div className="min-w-0">
                                <p className="text-body font-medium text-text truncate">{dept.name}</p>
                                <p className="text-small text-text-muted">
                                  {memberCount} {memberCount === 1 ? 'user' : 'users'} assigned
                                </p>
                              </div>
                              <Button
                                type="button"
                                variant="destructive"
                                size="sm"
                                onClick={() => setDepartmentToRemove(dept)}
                              >
                                <Trash2 className="size-4" aria-hidden="true" />
                                Remove
                              </Button>
                            </div>
                          )
                        })}
                      </div>
                    )}
                  </Card>
                </div>
              </div>
            </TabsContent>
          )}
        </Tabs>
      </div>

      <Modal
        open={inviteOpen}
        onOpenChange={setInviteOpen}
        title="Invite user"
        description="Send an activation link via email. The invitation is recorded in the audit log."
        size="sm"
        footer={
          <>
            <Button variant="secondary" type="button" onClick={() => setInviteOpen(false)}>
              Cancel
            </Button>
            <Button
              type="submit"
              form="invite-user-form"
              loading={inviteMutation.isPending}
              disabled={!formData.email.trim() || !formData.fullName.trim()}
            >
              Send invite
            </Button>
          </>
        }
      >
        <form
          id="invite-user-form"
          onSubmit={(e) => {
            e.preventDefault()
            inviteMutation.mutate()
          }}
          className="space-y-4"
        >
          <Input
            label="Email"
            type="email"
            required
            value={formData.email}
            onChange={(e) => setFormData((p) => ({ ...p, email: e.target.value }))}
            placeholder="name@example.org"
          />
          <Input
            label="Full name"
            required
            value={formData.fullName}
            onChange={(e) => setFormData((p) => ({ ...p, fullName: e.target.value }))}
            placeholder="Asha Rao"
          />
          <Select
            label="Role"
            value={formData.role}
            onChange={(e) => setFormData((p) => ({ ...p, role: e.target.value }))}
          >
            {ROLES.map((r) => (
              <option key={r.value} value={r.value}>
                {r.label}
              </option>
            ))}
          </Select>
          <Select
            label="Department (optional)"
            value={formData.departmentId}
            onChange={(e) => setFormData((p) => ({ ...p, departmentId: e.target.value }))}
          >
            <option value="">No department</option>
            {departments.map((dept) => (
              <option key={dept.id} value={dept.id}>
                {dept.name}
              </option>
            ))}
          </Select>
          <Input
            label="Badge ID (optional)"
            value={formData.badgeId}
            onChange={(e) => setFormData((p) => ({ ...p, badgeId: e.target.value }))}
            placeholder="BR-0001"
          />
        </form>
      </Modal>

      <ConfirmDialog
        open={Boolean(inviteTargetToRemove)}
        onOpenChange={(open) => {
          if (!open) setInviteTargetToRemove(null)
        }}
        title="Remove pending invite"
        description={
          inviteTargetToRemove
            ? `Revoke the invitation for ${inviteTargetToRemove.fullName} (${inviteTargetToRemove.email})? Their pending account will be removed and this action will be recorded in the audit log.`
            : ''
        }
        confirmLabel="Remove invite"
        tone="destructive"
        loading={removeInviteMutation.isPending}
        onConfirm={() => removeInviteMutation.mutateAsync(inviteTargetToRemove.id)}
      />

      <ConfirmDialog
        open={Boolean(userTargetToRemove)}
        onOpenChange={(open) => {
          if (!open) setUserTargetToRemove(null)
        }}
        title="Remove disabled user"
        description={
          userTargetToRemove
            ? `Remove ${userTargetToRemove.fullName} (${userTargetToRemove.email})? Accounts without authored cases, documents, or approvals will be deleted and the action will be recorded in the audit log.`
            : ''
        }
        confirmLabel="Remove user"
        tone="destructive"
        loading={removeUserMutation.isPending}
        onConfirm={() => removeUserMutation.mutateAsync(userTargetToRemove.id)}
      />

      <ConfirmDialog
        open={Boolean(departmentToRemove)}
        onOpenChange={(open) => {
          if (!open) setDepartmentToRemove(null)
        }}
        title="Remove department"
        description={
          departmentToRemove
            ? `Remove "${departmentToRemove.name}"? Any users currently assigned to this department will be set to "No department" and this action will be recorded in the audit log.`
            : ''
        }
        confirmLabel="Remove department"
        tone="destructive"
        loading={deleteDepartmentMutation.isPending}
        onConfirm={() => deleteDepartmentMutation.mutateAsync(departmentToRemove.id)}
      />
    </div>
  )
}
