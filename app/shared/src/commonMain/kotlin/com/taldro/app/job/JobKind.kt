package com.taldro.app.job

/** What a Tape row did (spec 5.7). `CheckOut` is a move whose target is the root. */
enum class JobKind { Stow, Move, CheckOut, Restore, Link, Create, Quantity }
