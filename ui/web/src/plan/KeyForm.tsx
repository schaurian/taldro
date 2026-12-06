import { Button, Group, Stack, Text, Textarea, Title } from '@mantine/core'
import { useState } from 'react'
import type { ReactNode } from 'react'

import { useToast } from '@/components/Toasts'
import { DemoLock } from '@/demo/DemoLock'
import { CircleAlert, inline } from './icons'

import {
  KEY_DESCRIPTION,
  KEY_HEADING,
  KEY_LABEL,
  KEY_PLACEHOLDER,
  KEY_SUBMIT,
  KEY_SUBMITTING,
  keyAccepted,
  keyRefusalLine,
} from './copy'
import { useRedeemPlan } from './usePlan'

/**
 * Every whitespace character, anywhere in it: a key arrives by mail and mail clients wrap and
 * indent long lines. The API removes them too; removing them here as well means the field shows
 * exactly what will be sent.
 */
export function normalizeKey(raw: string): string {
  return raw.replace(/\s+/g, '')
}

/**
 * Enter a plan key. The key lives in this component's state while it is being pasted, travels in
 * the body of ONE request, and is let go of the moment that request succeeds: the field is
 * cleared and the mutation -- which holds it as its `variables` -- is reset, so with the hook's
 * `gcTime: 0` it leaves the cache on the next tick. Nothing here writes page storage, the
 * address or the log.
 *
 * The field has no `name` and the form is `method="post"`: even a native submit, with every
 * script gone, could not put the key into an address. `spellCheck={false}` because enhanced
 * spell-checking sends what is typed to a cloud service.
 */
export function KeyForm({ hint }: { hint: string }): ReactNode {
  const redeem = useRedeemPlan()
  const toast = useToast()
  const [typed, setTyped] = useState('')

  return (
    <form
      method="post"
      noValidate
      onSubmit={(e) => {
        e.preventDefault()
        if (typed === '' || redeem.isPending) return
        redeem.mutate(typed, {
          onSuccess: (plan) => {
            setTyped('')
            redeem.reset()
            toast(keyAccepted(plan))
          },
        })
      }}
    >
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {KEY_HEADING}
        </Title>
        <Text size="sm" c="dimmed">
          {hint}
        </Text>
        <Textarea
          label={KEY_LABEL}
          description={KEY_DESCRIPTION}
          placeholder={KEY_PLACEHOLDER}
          value={typed}
          onChange={(e) => setTyped(normalizeKey(e.currentTarget.value))}
          autosize
          minRows={3}
          maxRows={8}
          autoComplete="off"
          autoCorrect="off"
          autoCapitalize="off"
          spellCheck={false}
        />
        {/* The refusal, worded by its reason; a refused key stays in the field so a truncated
            paste is fixed with one edit. */}
        {redeem.isError ? (
          <Text size="sm" c="danger" role="alert">
            <CircleAlert style={inline} />
            {keyRefusalLine(redeem.error)}
          </Text>
        ) : null}
        <Group>
          <DemoLock>
            <Button
              type="submit"
              disabled={typed === '' || redeem.isPending}
              loading={redeem.isPending}
            >
              {redeem.isPending ? KEY_SUBMITTING : KEY_SUBMIT}
            </Button>
          </DemoLock>
        </Group>
      </Stack>
    </form>
  )
}
