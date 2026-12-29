package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class IntakeReceiptStoreTest {
    @Test
    fun publishesOnlyCompleteReceiptAndIgnoresDamage() {
        val root = Files.createTempDirectory("intake-receipts").toFile()
        val job = "dc1a818a-d388-40a3-b145-580eb848e760"
        val receipt =
            IntakeReceiptStore.Receipt(
                "https://media.example/movie.mp4?token=one",
                "direct-mp4",
                "4479ab13-893c-44b7-b5e1-97d2e6d7de02",
                123,
                "a".repeat(64),
            )
        try {
            val store = IntakeReceiptStore(root)
            val directory = store.directory(job)
            val attempt =
                IntakeReceiptStore.Attempt(
                    receipt.url,
                    DirectMp4Source.Probe(receipt.url, "movie.mp4", 123),
                )
            store.writeAttempt(job, attempt)
            assertEquals(attempt, store.attempt(job))
            File(directory, "receipt.pending").writeText("half-written")
            assertTrue(store.matching(receipt.url, receipt.formatId).isEmpty())
            File(directory, "receipt.pending").delete()
            store.write(job, receipt)
            assertEquals(listOf(receipt), store.matching(receipt.url, receipt.formatId))
            File(directory, "receipt.bin").appendText("corruption")
            assertTrue(store.matching(receipt.url, receipt.formatId).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
