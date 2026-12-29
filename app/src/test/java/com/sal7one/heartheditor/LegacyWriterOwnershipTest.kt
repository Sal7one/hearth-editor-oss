package com.sal7one.heartheditor

import org.junit.Assert.*
import org.junit.Test

class LegacyWriterOwnershipTest {
    @Test fun exclusiveLeaseRefusesActiveWritersAndBlocksNewOnes() {
        val gate = LegacyWriterGate()
        val writer = gate.beginWriter()
        assertNull(gate.tryExclusive())
        writer.close()
        writer.close()
        val exclusive = requireNotNull(gate.tryExclusive())
        assertNull(gate.tryExclusive())
        assertThrows(IllegalStateException::class.java) { gate.beginWriter() }
        exclusive.close()
        exclusive.close()
        gate.beginWriter().close()
    }

    @Test fun productionMigrationLeaseRemainsUnavailableWithoutWriterProof() {
        assertNull(LegacyWriterOwnership.tryMigrationLease())
    }

    @Test fun everyOverlappingWriterMustFinishBeforeExclusiveOwnership() {
        val gate = LegacyWriterGate()
        val first = gate.beginWriter()
        val second = gate.beginWriter()
        first.close()
        assertNull(gate.tryExclusive())
        second.close()
        requireNotNull(gate.tryExclusive()).close()
    }
}
