/**
 * The one content width of every signed-in screen, in px (release polish 2026-12-09, review #11).
 *
 * The shell's main column is capped at this and centred; a screen fills it and does not narrow
 * itself again. Before, Settings cards stopped at 480, Look up at 720, Printers at 760 and Items at
 * the shell's 1100, so moving between screens moved the left edge and the right edge of the page.
 * 880 holds a two-up card grid and a form with its help text side by side, and is still a readable
 * measure for the few paragraphs that span it (those keep their own `maw` on the `Text`).
 */
export const CONTENT_WIDTH = 880
