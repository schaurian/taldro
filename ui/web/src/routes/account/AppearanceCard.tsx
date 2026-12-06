import { Paper, SegmentedControl, Stack, Text, Title, useMantineColorScheme } from '@mantine/core'
import type { MantineColorScheme } from '@mantine/core'
import { useId } from 'react'

import { applyThemeColor } from '@/lib/colorScheme'

const OPTIONS: { value: MantineColorScheme; label: string }[] = [
  { value: 'auto', label: 'System' },
  { value: 'light', label: 'Light' },
  { value: 'dark', label: 'Dark' },
]

/**
 * Appearance (docs/design/monochrome.md, section 9): System, Light or Dark. System follows the
 * device and changes with it; the other two hold whatever the device says. The choice is this
 * browser's, not the account's -- it lives in `localStorage`, beside the page it styles.
 */
export function AppearanceCard() {
  const { colorScheme, setColorScheme } = useMantineColorScheme()
  const headingId = useId()
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg" id={headingId}>
          Appearance
        </Title>
        <SegmentedControl
          aria-labelledby={headingId}
          data={OPTIONS}
          value={colorScheme}
          onChange={(value) => {
            const scheme = value as MantineColorScheme
            setColorScheme(scheme)
            applyThemeColor(scheme)
          }}
        />
        <Text size="sm" c="dimmed">
          System follows this device&apos;s light or dark setting.
        </Text>
      </Stack>
    </Paper>
  )
}
