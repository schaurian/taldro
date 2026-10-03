package com.taldro.app.platform

/** Memory on iOS, as `importResume`: the review survives a backgrounded screen, not a killed process. */
actual fun receiptFiles(): ReceiptFiles = ReceiptFiles.InMemory()
