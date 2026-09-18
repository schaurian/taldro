/**
 * The Clipboard API is typed as always present and is genuinely absent on an insecure origin, in
 * an older browser and in jsdom. A rejection means a value somebody believes was copied, so both
 * arms are always handled by the caller.
 *
 * One module, because two screens copy something a person cannot retype: an invite link, and a
 * token that is shown exactly once.
 */
export function copyToClipboard(text: string): Promise<void> {
  const clipboard: Clipboard | undefined = navigator.clipboard
  if (clipboard === undefined) return Promise.reject(new Error('no clipboard in this browser'))
  return clipboard.writeText(text)
}
