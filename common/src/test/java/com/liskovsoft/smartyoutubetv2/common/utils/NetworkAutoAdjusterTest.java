package com.liskovsoft.smartyoutubetv2.common.utils;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Freshtube v34.29: verifies that the network self-healing classifier only
 * reacts to concrete connectivity / TLS evidence and unwraps the real cause.
 */
public class NetworkAutoAdjusterTest {
    @Test
    public void rootCauseUnwrapsWrappedIOException() {
        IOException cause = new SocketTimeoutException("Read timed out");
        IllegalStateException outer = new IllegalStateException(
                "Interrupted OkHttp request to https://www.google.com/js/th/example.js", cause);
        assertEquals(cause, NetworkAutoAdjuster.rootCause(outer));
    }

    @Test
    public void connectivityFailureMatchesIoAndTimeout() {
        assertTrue(NetworkAutoAdjuster.isConnectivityFailure(
                new SocketTimeoutException("Read timed out"), "Read timed out"));
        assertTrue(NetworkAutoAdjuster.isConnectivityFailure(
                new UnknownHostException("Unable to resolve host"), "Unable to resolve host"));
        assertTrue(NetworkAutoAdjuster.isConnectivityFailure(
                new IOException("Connection reset"), "Connection reset"));
    }

    @Test
    public void connectivityFailureIgnoresApplicationErrors() {
        assertFalse(NetworkAutoAdjuster.isConnectivityFailure(
                new IllegalStateException("PoTokenException"), "PoTokenException"));
        assertFalse(NetworkAutoAdjuster.isConnectivityFailure(
                new IllegalArgumentException("Unexpected token"), "Unexpected token"));
    }

    @Test
    public void tlsFailureOnlyMatchesCertificateOrHandshake() {
        assertTrue(NetworkAutoAdjuster.isTlsFailure("SSLHandshakeException", "Certificate pinned"));
        assertTrue(NetworkAutoAdjuster.isTlsFailure("IOException", "Trust anchor for certification path not found"));
        assertFalse(NetworkAutoAdjuster.isTlsFailure("SocketTimeoutException", "Read timed out"));
    }
}
