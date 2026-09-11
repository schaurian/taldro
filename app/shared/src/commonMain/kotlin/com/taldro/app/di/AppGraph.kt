package com.taldro.app.di

import kotlinx.coroutines.CoroutineScope

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit and no
 * lazy proxy. Task 1 holds the three values the shell needs; every later task inserts its parameters and properties
 * at the position that section fixes (engine: task 2; tokenStore, clock: 3; scanner, codeScanner, haptics: 5;
 * imageLoaderFactory: 6) and the order never changes afterwards.
 */
class AppGraph(
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
)
