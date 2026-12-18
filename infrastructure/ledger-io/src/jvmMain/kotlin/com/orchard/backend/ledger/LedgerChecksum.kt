package com.orchard.backend.ledger

import java.security.MessageDigest
import java.util.HexFormat

fun sha256Utf8(value: String): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
