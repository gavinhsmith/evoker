package com.gavinhsmith.evoker;

/** An upstream still refuses requests (HTTP 429) after waiting: stop, rather than treat it as "no such version". */
final class RateLimitedException extends EvokerException {
    RateLimitedException(String message) {
        super(message);
    }
}
