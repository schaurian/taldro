package com.taldro.app.platform

import platform.UIKit.UIDevice

actual fun platformName(): String = "iOS"

actual fun osVersion(): String = UIDevice.currentDevice.systemVersion
