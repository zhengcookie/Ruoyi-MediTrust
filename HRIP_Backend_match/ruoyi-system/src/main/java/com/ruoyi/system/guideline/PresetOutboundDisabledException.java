package com.ruoyi.system.guideline;

/** Thrown before any network I/O when outbound calling is disabled or server configuration is missing. */
public final class PresetOutboundDisabledException extends RuntimeException {
    public PresetOutboundDisabledException(String message) { super(message); }
}
