package com.taldro.app.platform

/**
 * The **Name A–Z** order: the device locale's collation, the web's `a.name.localeCompare(b.name)`
 * (`ListPage.tsx`). A lowercased code-point compare put `Äxte` and `Ölkanne` after `Zange`; a collator
 * folds the diacritic at the first level, the way the browser does.
 */
expect fun nameCollator(): Comparator<String>
