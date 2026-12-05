package com.fimagena.libptp.ptpip;

import com.fimagena.libptp.PtpOperation;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.LinkedBlockingDeque;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StreamingPacketTest {

    @Test
    public void streamsLarge128MbSingleDataPacketWithConstantMemory() throws Exception {
        long payloadBytes = 128L * 1024L * 1024L;
        long txId = 42L;
        InputStream wire = new SyntheticPtpDataInputStream(PtpIpPacket.PKT_Data, txId, payloadBytes);
        CountingOutputStream sink = new CountingOutputStream();
        List<Long> reportedProgress = new ArrayList<>();

        PtpIpPacket pkt = PtpIpPacket.readPacket(
            wire,
            (packet, loadedBytes) -> reportedProgress.add(loadedBytes),
            new PtpIpPacket.StreamTarget(txId, sink)
        );

        assertTrue(pkt instanceof PtpIpPacket.Data);
        PtpIpPacket.Data dataPkt = (PtpIpPacket.Data) pkt;
        assertEquals(txId, dataPkt.mTransactionId);
        assertEquals(payloadBytes, dataPkt.mStreamedByteCount);
        assertEquals(0, dataPkt.mDataPayload.length);
        assertEquals(payloadBytes, sink.bytesWritten);
        assertTrue("Expected throttled progress updates", reportedProgress.size() > 1);
        for (int i = 1; i < reportedProgress.size(); i++) {
            assertTrue(reportedProgress.get(i) >= reportedProgress.get(i - 1));
        }
        assertEquals(payloadBytes, reportedProgress.get(reportedProgress.size() - 1).longValue());
    }

    @Test
    public void handlesZeroByteEndDataPacketInStreamingMode() throws Exception {
        long txId = 42L;
        InputStream wire = new SyntheticPtpDataInputStream(PtpIpPacket.PKT_EndData, txId, 0L);
        CountingOutputStream sink = new CountingOutputStream();

        PtpIpPacket pkt = PtpIpPacket.readPacket(
            wire,
            (packet, loadedBytes) -> {},
            new PtpIpPacket.StreamTarget(txId, sink)
        );

        assertTrue(pkt instanceof PtpIpPacket.EndData);
        PtpIpPacket.EndData endPkt = (PtpIpPacket.EndData) pkt;
        assertEquals(txId, endPkt.mTransactionId);
        assertEquals(0L, endPkt.mStreamedByteCount);
        assertEquals(0, endPkt.mDataPayload.length);
        assertEquals(0L, sink.bytesWritten);
    }

    @Test
    public void dataBufferStreamingModeNeverAllocatesAndReturnsEmptyReadObject() {
        DataBuffer buf = new DataBuffer();
        buf.enableStreaming(new ByteArrayOutputStream());
        buf.recordStreamedBytes(717_247_824L);
        assertEquals(717_247_824L, buf.size());
        assertEquals(0, buf.readObject().length);
    }

    @Test
    public void dataBufferWriteAndReadUInt64PreservesTenGbAndUnknownLength() throws Exception {
        long tenGb = 10L * 1024L * 1024L * 1024L;
        DataBuffer out = new DataBuffer();
        out.writeUInt64(tenGb);
        out.writeUInt64(-1L);

        DataBuffer in = new DataBuffer(out.getData());
        assertEquals(tenGb, in.readUInt64());
        assertEquals(-1L, in.readUInt64());
    }

    @Test
    public void streamsMultiPacketTenGbObjectWithUnknownStartDataLength() throws Exception {
        long gb3 = 3L * 1024L * 1024L * 1024L;
        long gb4 = 4L * 1024L * 1024L * 1024L;
        long total = gb3 + gb3 + gb4;
        runTenGbSessionTest(-1L, new long[]{gb3, gb3, gb4}, 0L, 0L, total);
    }

    @Test
    public void streamsMultiPacketTenGbObjectWithKnown64BitLength() throws Exception {
        long gb3 = 3L * 1024L * 1024L * 1024L;
        long gb4 = 4L * 1024L * 1024L * 1024L;
        long total = gb3 + gb3 + gb4;
        runTenGbSessionTest(total, new long[]{gb3, gb3, gb4}, 0L, total, total);
    }

    private void runTenGbSessionTest(
        long startDataLength,
        long[] dataPacketSizes,
        long endDataSize,
        long expectedReportedTotal,
        long expectedFinalBytes
    ) throws Exception {
        BlockingDeque<PtpIpPacket> queue = new LinkedBlockingDeque<>();
        FakePtpIpConnection conn = new FakePtpIpConnection(queue, startDataLength, dataPacketSizes, endDataSize);
        PtpIpSession session = new PtpIpSession(conn, queue);
        session.setOpened(true);

        PtpOperation.Request req = PtpOperation.createRequest(PtpOperation.OPSCODE_GetObject);
        req.setParameters(new long[]{1L});

        List<Long> loadedList = new ArrayList<>();
        List<Long> expectedList = new ArrayList<>();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();

        PtpOperation.Response response = session.executeTransaction(
            req,
            (request, loaded, expected) -> {
                loadedList.add(loaded);
                expectedList.add(expected);
            },
            sink
        );
        response.validate();

        assertTrue(response.isSuccess());
        assertTrue(conn.streamTargetSet);
        assertTrue(conn.streamTargetCleared);
        assertTrue("Expected progress callbacks", !loadedList.isEmpty());
        for (int i = 0; i < loadedList.size(); i++) {
            assertEquals(expectedReportedTotal, expectedList.get(i).longValue());
            if (i > 0) assertTrue(loadedList.get(i) >= loadedList.get(i - 1));
        }
        assertEquals(expectedFinalBytes, loadedList.get(loadedList.size() - 1).longValue());
    }

    private static final class FakePtpIpConnection extends PtpIpConnection {
        private final BlockingDeque<PtpIpPacket> queue;
        private final long startDataLength;
        private final long[] dataPacketSizes;
        private final long endDataSize;
        boolean streamTargetSet = false;
        boolean streamTargetCleared = false;

        FakePtpIpConnection(
            BlockingDeque<PtpIpPacket> queue,
            long startDataLength,
            long[] dataPacketSizes,
            long endDataSize
        ) {
            this.queue = queue;
            this.startDataLength = startDataLength;
            this.dataPacketSizes = dataPacketSizes;
            this.endDataSize = endDataSize;
        }

        @Override public boolean isClosed() {
            return false;
        }

        @Override protected void setStreamTarget(long transactionId, OutputStream out) {
            streamTargetSet = true;
        }

        @Override protected void clearStreamTarget(long transactionId) {
            streamTargetCleared = true;
        }

        @Override protected void sendCommandChannelPacket(PtpIpPacket packet) {
            if (packet instanceof PtpIpPacket.OperationRequest) {
                long txId = ((PtpIpPacket.OperationRequest) packet).mTransactionId;
                queue.add(new PtpIpPacket.StartData(txId, startDataLength));
                for (long chunk : dataPacketSizes) {
                    PtpIpPacket.Data dataPkt = new PtpIpPacket.Data();
                    dataPkt.mTransactionId = txId;
                    dataPkt.mDataPayload = new byte[0];
                    dataPkt.mStreamedByteCount = chunk;
                    queue.add(dataPkt);
                }
                PtpIpPacket.EndData endPkt = new PtpIpPacket.EndData();
                endPkt.mTransactionId = txId;
                endPkt.mDataPayload = new byte[0];
                endPkt.mStreamedByteCount = endDataSize;
                queue.add(endPkt);
                queue.add(new PtpIpPacket.OperationResponse(PtpOperation.RSPCODE_OK, txId, new long[0]));
            }
        }
    }

    private static final class CountingOutputStream extends OutputStream {
        long bytesWritten = 0L;

        @Override public void write(int b) {
            bytesWritten++;
        }

        @Override public void write(byte[] b, int off, int len) {
            bytesWritten += len;
        }
    }

    /** Generates `[uint32 len][uint32 type][uint32 txId][payload...]` lazily without allocating payload RAM. */
    private static final class SyntheticPtpDataInputStream extends InputStream {
        private final byte[] header = new byte[12];
        private final long totalSize;
        private long pos = 0L;

        SyntheticPtpDataInputStream(int packetType, long txId, long payloadLength) {
            long packetLen = 12L + payloadLength;
            putUInt32LE(header, 0, packetLen);
            putUInt32LE(header, 4, packetType);
            putUInt32LE(header, 8, txId);
            this.totalSize = packetLen;
        }

        private static void putUInt32LE(byte[] dst, int off, long val) {
            dst[off] = (byte) (val & 0xFFL);
            dst[off + 1] = (byte) ((val >>> 8) & 0xFFL);
            dst[off + 2] = (byte) ((val >>> 16) & 0xFFL);
            dst[off + 3] = (byte) ((val >>> 24) & 0xFFL);
        }

        @Override public int read() {
            if (pos >= totalSize) return -1;
            int out = pos < 12 ? (header[(int) pos] & 0xFF) : ((int) (pos & 0x7FL));
            pos++;
            return out;
        }

        @Override public int read(byte[] b, int off, int len) {
            if (pos >= totalSize) return -1;
            int count = (int) Math.min((long) len, totalSize - pos);
            int i = 0;
            while (i < count && pos < 12) {
                b[off + i] = header[(int) pos];
                pos++;
                i++;
            }
            if (i < count) {
                int fillLen = count - i;
                // Deterministic lightweight fill without extra allocations
                for (int k = 0; k < fillLen; k++) {
                    b[off + i + k] = (byte) ((pos + k) & 0x7F);
                }
                pos += fillLen;
            }
            return count;
        }
    }
}
