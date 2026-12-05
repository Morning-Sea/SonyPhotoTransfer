/*  Copyright (C) 2017 Fimagena (fimagena at gmail dot com)

    This file is part of libptp.

    This library is free software; you can redistribute it and/or
    modify it under the terms of the GNU Lesser General Public
    License as published by the Free Software Foundation; either
    version 2.1 of the License, or (at your option) any later version.

    This library is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
    Lesser General Public License for more details.

    You should have received a copy of the GNU Lesser General Public
    License along with this library; see the file COPYING.  If not, 
    see <http://www.gnu.org/licenses/>.
*/

package com.fimagena.libptp.ptpip;

import com.fimagena.libptp.PtpEvent;
import com.fimagena.libptp.PtpExceptions;
import com.fimagena.libptp.PtpOperation;
import com.fimagena.libptp.PtpTransport;

import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.logging.Logger;


public class PtpIpSession implements PtpTransport.Session {
    private PtpIpConnection mPtpIpConnection;
    private long mLastTransactionId;
    private boolean mIsOpened = false;

    private BlockingDeque<PtpIpPacket> mTransactionPacketInQueue;

    private enum TransactionStatus {REQUEST_SENT, DATA_STARTED, DATA_ENDED, RESPONSE_RECEIVED}

    private final static Logger LOG = Logger.getLogger(Logger.GLOBAL_LOGGER_NAME);


    public PtpIpSession(PtpIpConnection ptpIpConnection, BlockingDeque<PtpIpPacket> transactionPacketInQueue) {
        mPtpIpConnection = ptpIpConnection;
        mLastTransactionId = 0;
        mTransactionPacketInQueue = transactionPacketInQueue;
    }

    protected void setOpened(boolean isOpened) {mIsOpened = isOpened;}
    protected boolean isOpened() {return mIsOpened;}

    private void testStatus(TransactionStatus currentStatus, TransactionStatus expectedStatus, PtpIpPacket packet) throws PtpIpExceptions.ProtocolViolation {
        testStatus(currentStatus, new TransactionStatus[] {expectedStatus}, packet);
    }
    private void testStatus(TransactionStatus currentStatus, TransactionStatus[] expectedStatus, PtpIpPacket packet) throws PtpIpExceptions.ProtocolViolation {
        for (TransactionStatus status : expectedStatus)
            if (currentStatus == status) return;
        throw new PtpIpExceptions.ProtocolViolation("Wrong PacketType: Received \"" + packet.getClass().getSimpleName() + "\" but currently in transaction status \"" + currentStatus.name() + "\"");
    }


    @Override public PtpOperation.Response executeTransaction(PtpOperation.Request request) throws PtpIpExceptions.MalformedPacket, PtpIpExceptions.ProtocolViolation, PtpTransport.TransportIOError, PtpIpExceptions.OperationFailed {
        return executeTransaction(request, null, null);
    }
    @Override public synchronized PtpOperation.Response executeTransaction(PtpOperation.Request request, DataLoadListener listener) throws PtpIpExceptions.MalformedPacket, PtpIpExceptions.ProtocolViolation, PtpTransport.TransportIOError, PtpIpExceptions.OperationFailed {
        return executeTransaction(request, listener, null);
    }
    @Override public synchronized PtpOperation.Response executeTransaction(PtpOperation.Request request, DataLoadListener listener, OutputStream outputStream) throws PtpIpExceptions.MalformedPacket, PtpIpExceptions.ProtocolViolation, PtpTransport.TransportIOError, PtpIpExceptions.OperationFailed {
        mLastTransactionId++;
        return executeTransaction(request, mLastTransactionId, listener, outputStream);
    }
    protected PtpOperation.Response executeNullTransaction(PtpOperation.Request request) throws PtpIpExceptions.MalformedPacket, PtpIpExceptions.ProtocolViolation, PtpTransport.TransportIOError, PtpIpExceptions.OperationFailed {
        return executeTransaction(request, 0, null, null);
    }
    private synchronized PtpOperation.Response executeTransaction(PtpOperation.Request request, long transactionId, DataLoadListener listener, OutputStream outputStream) throws PtpIpExceptions.MalformedPacket, PtpIpExceptions.ProtocolViolation, PtpTransport.TransportIOError, PtpIpExceptions.OperationFailed {
        // synchronized so that there's only one transaction executing at a time per session

        if (!mIsOpened && (transactionId != 0))
            throw new PtpIpExceptions.ProtocolViolation("Cannot execute transactions without opening session first!");

        if (outputStream != null) {
            mPtpIpConnection.setStreamTarget(transactionId, outputStream);
        }

        try {
            // -------------------------------------------------------------------------------------
            // Send OperationRequest (+ data if required)

            LOG.info("PTP: Request out: ==> " + request.toString());

            PtpIpPacket.OperationRequest requestPacket = new PtpIpPacket.OperationRequest(request.hasData(), request.getOperationCode(), transactionId, request.getParameters());
            try {
                mPtpIpConnection.sendCommandChannelPacket(requestPacket);
                if (request.hasData()) {
                    DataBuffer dataBuffer = new DataBuffer();
                    request.getData().writeToBuffer(dataBuffer);
                    mPtpIpConnection.sendCommandChannelPacket(new PtpIpPacket.StartData(transactionId, dataBuffer.size()));
                    if (dataBuffer.size() > 0)
                        mPtpIpConnection.sendCommandChannelPacket(new PtpIpPacket.Data(transactionId, dataBuffer));
                    mPtpIpConnection.sendCommandChannelPacket(new PtpIpPacket.EndData(transactionId, null));
                }
            }
            catch (IOException e) {throw new PtpIpExceptions.IOError(e);}
            TransactionStatus status = TransactionStatus.REQUEST_SENT;

            // -------------------------------------------------------------------------------------
            // Wait for and read response

            long dataRemaining = 0;
            boolean unknownDataLength = false;
            DataBuffer dataIn = null;
            PtpOperation.Response response = PtpOperation.createResponse(request);

            while (status != TransactionStatus.RESPONSE_RECEIVED) {
                // takeBlocking with cancellation & closed-connection awareness
                PtpIpPacket packet = null;
                while (packet == null) {
                    if (Thread.currentThread().isInterrupted() || mPtpIpConnection.isClosed()) {
                        throw new PtpIpExceptions.IOError(new IOException("Transaction cancelled or connection closed"));
                    }
                    try {
                        packet = mTransactionPacketInQueue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new PtpIpExceptions.IOError(new IOException("Transaction interrupted", e));
                    }
                }

                // if Error --> throw Exception
                PtpIpExceptions.testError(packet);

                // if LoadStatus --> report onwards if we're receiving data and have a listener
                if (packet instanceof PtpIpPacket.LoadStatus) {
                    PtpIpPacket subPacket = ((PtpIpPacket.LoadStatus) packet).mLoadedPacket;
                    if ((subPacket instanceof PtpIpPacket.Data) || (subPacket instanceof PtpIpPacket.EndData)) {
                        if (listener != null && dataIn != null &&
                            (status == TransactionStatus.DATA_STARTED || status == TransactionStatus.DATA_ENDED)) {
                            long packetLoaded = Math.max(0L, ((PtpIpPacket.LoadStatus) packet).mLoadedBytes);
                            if (unknownDataLength) {
                                listener.onDataLoaded(request, dataIn.size() + packetLoaded, 0L);
                            } else {
                                long total = dataIn.size() + dataRemaining;
                                long loaded = Math.min(dataIn.size() + packetLoaded, total);
                                listener.onDataLoaded(request, loaded, total);
                            }
                        }
                    }
                }

                // if Event (must be cancel) --> abort if right transaction ID
                else if (packet instanceof PtpIpPacket.Event) {
                    // this cannot happen, since we only put cancel-packets into the queue - but we'll double check anyway
                    if (((PtpIpPacket.Event) packet).mEventCode != PtpEvent.EVENTCODE_CancelTransaction)
                        throw new PtpIpExceptions.ProtocolViolation("Non-cancel event packet in transaction queue!");
                    if (((PtpIpPacket.Event) packet).mTransactionId > transactionId)           // this shouldn't happen but let's make sure
                        throw new PtpIpExceptions.ProtocolViolation("Received cancel-packet for future transaction!");
                    if (((PtpIpPacket.Event) packet).mTransactionId < transactionId) continue; // must refer to an old transaction that finished - ignore

                    throw new PtpIpExceptions.OperationFailed("Device cancelled transaction!", 0);
                }

                // if TransactionPacket --> check transactionId and process packet-types
                else if (packet instanceof PtpIpPacket.TransactionPacket) {
                    if (((PtpIpPacket.TransactionPacket) packet).mTransactionId != transactionId)
                        throw new PtpIpExceptions.ProtocolViolation("Received wrong transaction-Id. Expected " + transactionId + ", received " + ((PtpIpPacket.TransactionPacket) packet).mTransactionId);

                    // if StartData --> check state and move to data receiving
                    if (packet instanceof PtpIpPacket.StartData) {
                        testStatus(status, TransactionStatus.REQUEST_SENT, packet);
                        long announcedLength = ((PtpIpPacket.StartData) packet).mDataLength;
                        if (announcedLength == -1L) {
                            // ISO 15740: 0xFFFFFFFFFFFFFFFF means unknown total length (used by some cameras for >4GB transfers)
                            unknownDataLength = true;
                            dataRemaining = 0L;
                        } else if (announcedLength < 0L) {
                            throw new PtpIpExceptions.ProtocolViolation("Invalid negative data length: " + announcedLength);
                        } else {
                            unknownDataLength = false;
                            dataRemaining = announcedLength;
                        }
                        if (outputStream != null) {
                            dataIn = new DataBuffer();
                            dataIn.enableStreaming(outputStream);
                        } else {
                            int initialCap = unknownDataLength ? 65536 : (int) Math.min(Math.max(dataRemaining, 0L), 65536L);
                            dataIn = new DataBuffer(initialCap);
                        }
                        status = TransactionStatus.DATA_STARTED;
                    }

                    // if Data --> check state and receive
                    else if (packet instanceof PtpIpPacket.Data) {
                        testStatus(status, TransactionStatus.DATA_STARTED, packet);
                        PtpIpPacket.Data dataPkt = (PtpIpPacket.Data) packet;
                        if (dataPkt.mStreamedByteCount >= 0L) {
                            if (!unknownDataLength) {
                                dataRemaining -= dataPkt.mStreamedByteCount;
                                if (dataRemaining < 0) throw new PtpIpExceptions.ProtocolViolation("Received Data but longer than announced!");
                            }
                            dataIn.recordStreamedBytes(dataPkt.mStreamedByteCount);
                        } else {
                            byte[] payload = dataPkt.mDataPayload;
                            if (!unknownDataLength) {
                                dataRemaining -= payload.length;
                                if (dataRemaining < 0) throw new PtpIpExceptions.ProtocolViolation("Received Data but longer than announced!");
                            }
                            dataIn.writeObject(payload);
                        }
                        mTransactionPacketInQueue.offerFirst(new PtpIpPacket.LoadStatus(packet, 0L));
                    }

                    // if EndData --> check state and move to response expected
                    else if (packet instanceof PtpIpPacket.EndData) {
                        testStatus(status, TransactionStatus.DATA_STARTED, packet);
                        PtpIpPacket.EndData endPkt = (PtpIpPacket.EndData) packet;
                        long chunkLen;
                        if (endPkt.mStreamedByteCount >= 0L) {
                            chunkLen = endPkt.mStreamedByteCount;
                            if (!unknownDataLength) {
                                dataRemaining -= chunkLen;
                                if (dataRemaining != 0) throw new PtpIpExceptions.ProtocolViolation("Received EndData but was expecting " + dataRemaining + " more; (EndData payload: " + chunkLen);
                            }
                            dataIn.recordStreamedBytes(chunkLen);
                        } else {
                            byte[] payload = endPkt.mDataPayload;
                            chunkLen = payload.length;
                            if (!unknownDataLength) {
                                dataRemaining -= chunkLen;
                                if (dataRemaining != 0) throw new PtpIpExceptions.ProtocolViolation("Received EndData but was expecting " + dataRemaining + " more; (EndData payload: " + chunkLen);
                            }
                            dataIn.writeObject(payload);
                        }
                        status = TransactionStatus.DATA_ENDED;
                        if (chunkLen != 0L) mTransactionPacketInQueue.offerFirst(new PtpIpPacket.LoadStatus(packet, 0L));
                    }

                    // if OperationResponse --> check state and complete transaction
                    else if (packet instanceof PtpIpPacket.OperationResponse) {
                        testStatus(status, new TransactionStatus[] {TransactionStatus.REQUEST_SENT, TransactionStatus.DATA_ENDED}, packet);
                        PtpIpPacket.OperationResponse ptpIpResponse = (PtpIpPacket.OperationResponse) packet;
                        response.setResponseCode(ptpIpResponse.mResponseCode);
                        response.setParameters(ptpIpResponse.mParameters);
                        if (dataIn != null) response.setData(dataIn);
                        status = TransactionStatus.RESPONSE_RECEIVED;
                    }
                }

                // if Other --> can't happen, there is nothing else --> Error
                else {
                    LOG.severe("PTPIPsession: Encountered unknown internal packet type!");
                    throw new PtpIpExceptions.MalformedPacket("Unknown internal packet type!");
                }
            }

            LOG.info("PTP: Response in: <== " + response.toString());

            return response;
        } finally {
            if (outputStream != null) {
                mPtpIpConnection.clearStreamTarget(transactionId);
            }
        }
    }

    @Override public void close() throws PtpTransport.TransportDataError, PtpTransport.TransportIOError, PtpTransport.TransportOperationFailed, PtpExceptions.PtpProtocolViolation {
        if (!isOpened()) return;
        PtpOperation.Response response = executeTransaction(PtpOperation.createRequest(PtpOperation.OPSCODE_CloseSession));
        response.validate();
        if (!response.isSuccess()) throw new PtpIpExceptions.OperationFailed("CloseSession", response.getResponseCode());
        mIsOpened = false;
    }
}
