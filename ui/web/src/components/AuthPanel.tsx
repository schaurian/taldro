import { Box, Center, Group, Paper, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { BrandMark } from './BrandMark'
import { LegalLinks } from './LegalLinks'

/**
 * The frame the three signed-out screens share: sign in, register, and the invite landing.
 *
 * They render their own `<main id="main">` rather than going through `AppShell`, because there is
 * no session yet and so no inventory nav, no switcher and no account menu to put in one. What
 * they do share is the shape -- the mark and the wordmark, one panel about 26rem wide, vertically centred on a
 * phone and near the top on a laptop -- and that is this component.
 */
export function AuthPanel({ title, children }: { title?: string; children: ReactNode }) {
  return (
    <Center component="main" id="main" mih="100dvh" p="md">
      <Box w="100%" maw={420}>
        {/* The mark next to the wordmark, the same pairing as the signed-in header and the app's
            own sign-in screen: the three clients share one look, and this is the first screen. */}
        <Group gap="xs" justify="center" wrap="nowrap" mb="lg">
          <BrandMark />
          <Text
            className="taldro-wordmark"
            fw={700}
            fz={26}
            c="var(--foreground)"
            style={{ letterSpacing: '-0.02em' }}
          >
            taldro
          </Text>
        </Group>
        <Paper withBorder radius="lg" p="lg" bg="var(--card)">
          <Stack gap="md">
            {title === undefined ? null : (
              <Title order={1} fz="xl">
                {title}
              </Title>
            )}
            {children}
          </Stack>
        </Paper>
        <LegalLinks />
      </Box>
    </Center>
  )
}
