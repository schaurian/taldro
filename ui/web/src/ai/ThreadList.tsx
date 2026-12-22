import { ActionIcon, Button, Group, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'
import type { ReactNode } from 'react'

import { useAi, useRetention } from '@/api/useServerInfo'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { AnchorLink } from '@/components/links'
import { Trash2 } from '@/components/icons'

import {
  THREADS_DELETE_ALL,
  THREADS_DELETE_ALL_BODY,
  THREADS_DELETE_ALL_CONFIRM,
  THREADS_DELETE_ALL_TITLE,
  THREADS_EMPTY,
  THREADS_HEADING,
  THREAD_DELETE,
  threadPrivacy,
  threadWhen,
} from './copy'
import { useDeleteThread, useDeleteThreads, useThreads } from './useAi'

/**
 * The conversations this person has had about this inventory: a list, a way into each one, a way
 * to remove one, a way to remove all of them, and one paragraph saying what is kept.
 *
 * A single delete is not confirmed and a delete-all is. This app confirms what is irreversible
 * AND hard to judge from what is on screen -- an inventory, a member, the whole trash -- and one
 * row of one's own words is neither: the row is right there, its title is the question, and the
 * cost of the mistake is asking it again.
 */
export function ThreadList({ inv, openId }: { inv: string; openId: string | null }): ReactNode {
  const { askDays } = useRetention()
  const ai = useAi()
  const list = useThreads(inv, ai.ask)
  const removeOne = useDeleteThread(inv)
  const removeAll = useDeleteThreads(inv)
  const [confirming, setConfirming] = useState(false)

  const threads = list.data?.threads ?? []

  return (
    <Stack gap="sm">
      <Title order={2} fz="md">
        {THREADS_HEADING}
      </Title>

      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />
      <ErrorBanner error={removeOne.error ?? removeAll.error} />

      {list.isSuccess && threads.length === 0 ? (
        <Text c="dimmed">{THREADS_EMPTY}</Text>
      ) : (
        <Stack
          component="ul"
          aria-label={THREADS_HEADING}
          gap="sm"
          p={0}
          style={{ listStyle: 'none' }}
        >
          {threads.map((t) => (
            <Group
              key={t.id}
              component="li"
              justify="space-between"
              align="center"
              wrap="nowrap"
              gap="sm"
            >
              <Stack gap={0} style={{ minWidth: 0 }}>
                <AnchorLink
                  to="/inv/$inv/ask/$threadId"
                  params={{ inv, threadId: t.id }}
                  fw={t.id === openId ? 700 : 500}
                  lineClamp={1}
                >
                  {t.title}
                </AnchorLink>
                <Text size="xs" c="dimmed">
                  {threadWhen(t.updated_at)}
                </Text>
              </Stack>
              {/* Icon only: the words did not fit beside a title at 390 px and were cut off.
                  The accessible name and the hover tooltip still say what it does. */}
              <ActionIcon
                type="button"
                variant="subtle"
                color="danger"
                size="lg"
                aria-label={THREAD_DELETE}
                title={THREAD_DELETE}
                onClick={() => removeOne.mutate(t.id)}
                disabled={removeOne.isPending}
              >
                <Trash2 size={18} />
              </ActionIcon>
            </Group>
          ))}
        </Stack>
      )}

      {/* The whole privacy story of this feature, in one paragraph, beside the list it is about
          and beside the two buttons that act on it, with the server's own number of days. */}
      <Text size="sm" c="dimmed">
        {threadPrivacy(askDays)}
      </Text>

      {threads.length > 0 ? (
        <Group>
          <Button
            type="button"
            variant="default"
            onClick={() => setConfirming(true)}
            disabled={removeAll.isPending}
          >
            {THREADS_DELETE_ALL}
          </Button>
        </Group>
      ) : null}

      <ConfirmDialog
        open={confirming}
        title={THREADS_DELETE_ALL_TITLE}
        body={THREADS_DELETE_ALL_BODY}
        confirmLabel={THREADS_DELETE_ALL_CONFIRM}
        destructive
        busy={removeAll.isPending}
        onConfirm={() => {
          removeAll.mutate(undefined, { onSuccess: () => setConfirming(false) })
        }}
        onCancel={() => setConfirming(false)}
      />
    </Stack>
  )
}
