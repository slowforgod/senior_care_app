package carefull.qa.rules

import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.precomposedStringWithCanonicalMapping

internal actual fun nfc(text: String): String = NSString.create(string = text).precomposedStringWithCanonicalMapping
