import { Paper, Stack, Text, Title } from '@mantine/core'
import { useQuery } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { BackupStatus } from '@/api/types'
import { CircleAlert, inline } from '@/components/icons'
import { formatRelative } from '@/lib/format'

/**
 * The scheduled backups' state (docs/superpowers/specs/2026-12-25-scheduled-backups.md, B7), for
 * the instance's operator. `GET /server/backup` answers everyone else 403, and this card is then
 * not there at all: a member has nothing to do about the server's backups.
 */
export function useBackupStatus() {
  return useQuery<BackupStatus, ApiError>({
    queryKey: qk.backup(),
    queryFn: () => unwrap(api.GET('/api/v1/server/backup')),
    // A 403 is the answer for everyone but the operator, not a failure worth asking again.
    retry: false,
  })
}

/** The one line, by the state the server computed: warning style for `stale` and `failing`. */
export function BackupLine({ status, now }: { status: BackupStatus; now?: Date }) {
  const last = formatRelative(status.last_success_at, now)
  switch (status.state) {
    case 'off':
      return (
        <Text size="sm" c="dimmed">
          Scheduled backups are off on this server. Set TALDRO_BACKUP_DIR to turn them on.
        </Text>
      )
    case 'pending':
      return (
        <Text size="sm" c="dimmed">
          Last backup: not yet. The first one runs shortly.
        </Text>
      )
    case 'ok':
      return (
        <Text size="sm" c="dimmed">
          Last backup: {last}
        </Text>
      )
    case 'stale':
      return (
        <Text size="sm" c="danger" role="status" data-warning="true">
          <CircleAlert style={inline} />
          Last backup: {last}. Backups have stopped running; check the server&apos;s log.
        </Text>
      )
    case 'failing':
      return (
        <Text size="sm" c="danger" role="status" data-warning="true">
          <CircleAlert style={inline} />
          The last backup failed: {status.last_error ?? 'no reason recorded'}. Last success: {last}.
        </Text>
      )
  }
}

export function BackupCard() {
  const status = useBackupStatus()
  // Off: nothing to see and nothing to do here -- an instance without scheduled backups (prod,
  // staging) keeps the account page it had.
  if (status.data === undefined || status.data.state === 'off') return null
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="xs">
        <Title order={2} fz="lg">
          Backups
        </Title>
        <BackupLine status={status.data} />
      </Stack>
    </Paper>
  )
}
