package com.gavinhsmith.evoker;

/** An upstream refuses requests (HTTP 429), also after waiting if that was asked for: not the same as "no such version". */
final class RateLimitedException extends EvokerException {
    /** When it may answer again. */
    final int seconds;

    RateLimitedException(String message, int seconds) {
        super(message);
        this.seconds = seconds;
    }
}
