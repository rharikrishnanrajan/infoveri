package com.legaldms.dmsbackend.storage;

/**
 * Upstream storage failure without exposing storage paths, keys or bodies.
 */
public class StorageException extends RuntimeException {

    private final int clientStatus;
    private final String errorCode;
    private final Integer upstreamStatus;
    private final String upstreamMessage;
    private final boolean outage;

    public StorageException(String message) {
        this(message, null, 502, "STORAGE_ERROR", null, null, false);
    }

    public StorageException(String message, Throwable cause) {
        this(message, cause, 502, "STORAGE_ERROR", null, null, false);
    }

    public StorageException(String message,
                            Throwable cause,
                            int clientStatus,
                            String errorCode,
                            Integer upstreamStatus,
                            String upstreamMessage,
                            boolean outage) {
        super(message, cause);
        this.clientStatus = clientStatus;
        this.errorCode = errorCode;
        this.upstreamStatus = upstreamStatus;
        this.upstreamMessage = upstreamMessage;
        this.outage = outage;
    }

    public int getClientStatus() {
        return clientStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Integer getUpstreamStatus() {
        return upstreamStatus;
    }

    public String getUpstreamMessage() {
        return upstreamMessage;
    }

    public boolean isOutage() {
        return outage;
    }
}
