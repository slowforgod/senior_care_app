package carefull.qa.rules

/** Unicode NFC via the platform (Foundation / java.text), so S4 matches Python `unicodedata.normalize('NFC')`. */
internal expect fun nfc(text: String): String
