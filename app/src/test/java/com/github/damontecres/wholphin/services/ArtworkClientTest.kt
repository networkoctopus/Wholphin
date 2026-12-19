package com.github.damontecres.wholphin.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkClientTest {
    private val server = "https://media.example.org/jellyfin/"

    @Test
    fun acceptsConfiguredOriginAndBasePath() {
        assertTrue(isServerUrl("https://media.example.org:443/jellyfin/Items/1/Images/Primary?tag=x", server))
        assertTrue(isServerUrl("https://media.example.org/Items/1/Images/Thumb", "https://media.example.org"))
    }

    @Test
    fun rejectsOtherOriginsAndPaths() {
        for (url in listOf(
            "http://media.example.org/jellyfin/Items/1",
            "https://media.example.org:8096/jellyfin/Items/1",
            "https://media.example.org.example.com/jellyfin/Items/1",
            "https://media.example.org@third.example.org/jellyfin/Items/1",
            "https://media.example.org/jellyfin2/Items/1",
            "https://media.example.org/jellyfin/../other/Items/1",
            "invalid",
        )) {
            assertFalse(url, isServerUrl(url, server))
        }
    }
}
