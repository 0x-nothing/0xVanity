package com.example.vanityaddress

data class VanityResult(
    val address: String,
    val privateKey: String,
    val attempts: Long,
    val elapsedMs: Long
)