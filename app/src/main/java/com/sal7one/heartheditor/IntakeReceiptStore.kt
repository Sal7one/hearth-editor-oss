package com.sal7one.heartheditor

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * App-private provenance. A receipt points to an ordinary project; URLs never enter its document.
 */
internal class IntakeReceiptStore(private val root: File) {
    data class Attempt(val requestUrl: String, val resolved: DirectMp4Source.Probe)

    data class Receipt(
        val url: String,
        val formatId: String,
        val projectId: String,
        val bytes: Long,
        val sha256: String,
    )

    fun directory(jobId: String): File {
        require(jobId.matches(UUID_PATTERN))
        check(root.isDirectory || root.mkdirs()) { "Cannot create intake storage" }
        return File(root, jobId).also { check(it.isDirectory || it.mkdir()) }
    }

    fun write(jobId: String, receipt: Receipt) {
        require(receipt.url.length in 1..2048 && receipt.formatId.length in 1..64)
        require(receipt.projectId.matches(UUID_PATTERN) && receipt.bytes > 0)
        require(receipt.sha256.matches(Regex("[a-f0-9]{64}")))
        val dir = directory(jobId)
        val pending = File(dir, "receipt.pending")
        val target = File(dir, "receipt.bin")
        check(!target.exists() && pending.createNewFile()) { "Intake receipt already exists" }
        try {
            FileOutputStream(pending).use { output ->
                DataOutputStream(output).use { data ->
                    data.writeInt(1)
                    data.writeUTF(receipt.url)
                    data.writeUTF(receipt.formatId)
                    data.writeUTF(receipt.projectId)
                    data.writeLong(receipt.bytes)
                    data.writeUTF(receipt.sha256)
                    data.flush()
                    output.fd.sync()
                }
            }
            check(pending.renameTo(target)) { "Cannot publish intake receipt" }
        } finally {
            pending.delete()
        }
    }

    fun writeAttempt(jobId: String, attempt: Attempt) {
        require(attempt.requestUrl.length in 1..2048 && attempt.resolved.url.length in 1..2048)
        val dir = directory(jobId)
        val pending = File(dir, "attempt.pending")
        val target = File(dir, "attempt.bin")
        check(!target.exists() && pending.createNewFile()) { "Intake attempt already exists" }
        try {
            FileOutputStream(pending).use { output ->
                DataOutputStream(output).use { data ->
                    data.writeInt(1)
                    data.writeUTF(attempt.requestUrl)
                    data.writeUTF(attempt.resolved.url)
                    data.writeUTF(attempt.resolved.title)
                    data.writeLong(attempt.resolved.estimatedBytes ?: -1)
                    data.flush()
                    output.fd.sync()
                }
            }
            check(pending.renameTo(target)) { "Cannot save intake attempt" }
        } finally {
            pending.delete()
        }
    }

    fun attempt(jobId: String): Attempt? =
        runCatching {
                require(jobId.matches(UUID_PATTERN))
                val file = File(root, jobId + "/attempt.bin")
                check(file.isFile && file.length() in 1..8192)
                DataInputStream(file.inputStream()).use { input ->
                    check(input.readInt() == 1)
                    val request = input.readUTF()
                    val url = input.readUTF()
                    val title = input.readUTF()
                    val bytes = input.readLong().takeIf { it >= 0 }
                    check(input.read() == -1)
                    check(request.length in 1..2048 && url.length in 1..2048)
                    Attempt(request, DirectMp4Source.Probe(url, title, bytes))
                }
            }
            .getOrNull()

    fun matching(url: String, formatId: String): List<Receipt> =
        root
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && it.name.matches(UUID_PATTERN) }
            .mapNotNull { read(File(it, "receipt.bin")) }
            .filter { it.url == url && it.formatId == formatId }

    fun receipt(jobId: String): Receipt? =
        if (jobId.matches(UUID_PATTERN)) read(File(root, jobId + "/receipt.bin")) else null

    private fun read(file: File): Receipt? =
        runCatching {
                check(file.isFile && file.length() in 1..8192)
                DataInputStream(file.inputStream()).use { input ->
                    check(input.readInt() == 1)
                    val receipt =
                        Receipt(
                            input.readUTF(),
                            input.readUTF(),
                            input.readUTF(),
                            input.readLong(),
                            input.readUTF(),
                        )
                    check(input.read() == -1)
                    check(receipt.projectId.matches(UUID_PATTERN) && receipt.bytes > 0)
                    check(receipt.sha256.matches(Regex("[a-f0-9]{64}")))
                    receipt
                }
            }
            .getOrNull()

    companion object {
        private val UUID_PATTERN =
            Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }
}
