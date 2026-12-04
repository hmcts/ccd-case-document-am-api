package uk.gov.hmcts.reform.ccd.documentam.client.dmstore;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.Options;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import uk.gov.hmcts.reform.ccd.documentam.ApplicationParams;
import uk.gov.hmcts.reform.ccd.documentam.configuration.ApplicationConfiguration;
import uk.gov.hmcts.reform.ccd.documentam.security.SecurityUtils;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the production dm-store HTTP clients from {@link ApplicationConfiguration} against a WireMock dm-store,
 * checking that the document bytes and the headers describing them reach the caller consistently.
 */
class DocumentStoreClientCompressedResponseTest {

    private static final byte[] PDF = "%PDF-1.7 readable document content".getBytes(StandardCharsets.US_ASCII);

    private WireMockServer dmStore;
    private CloseableHttpClient httpClient;
    private RestTemplate dmStoreRestTemplate;
    private DocumentStoreClient documentStoreClient;
    private UUID documentId;

    @BeforeEach
    void setUp() {
        documentId = UUID.randomUUID();
        dmStore = new WireMockServer(WireMockConfiguration.options()
            .dynamicPort()
            .useChunkedTransferEncoding(Options.ChunkedEncodingPolicy.NEVER));
        dmStore.start();

        final SecurityUtils securityUtils = mock(SecurityUtils.class);
        when(securityUtils.serviceAuthorizationHeaders()).thenReturn(new HttpHeaders());
        when(securityUtils.getUserInfo()).thenReturn(UserInfo.builder().uid("123").build());
        final ApplicationParams applicationParams = mock(ApplicationParams.class);
        when(applicationParams.getDocumentURL()).thenReturn(dmStore.baseUrl());
        when(applicationParams.getClientRequestHeadersToForward()).thenReturn(List.of("RANGE"));

        final ApplicationConfiguration configuration = new ApplicationConfiguration();
        ReflectionTestUtils.setField(configuration, "connectionTimeout", 5000);
        ReflectionTestUtils.setField(configuration, "readTimeout", 5000);
        ReflectionTestUtils.setField(configuration, "maxTotalHttpClient", 10);
        ReflectionTestUtils.setField(configuration, "maxSecondsIdleConnection", 10);
        ReflectionTestUtils.setField(configuration, "maxClientPerRoute", 10);
        ReflectionTestUtils.setField(configuration, "validateAfterInactivity", 1000);
        httpClient = configuration.httpClient();
        dmStoreRestTemplate = configuration.restTemplate();

        documentStoreClient =
            new DocumentStoreClient(securityUtils, dmStoreRestTemplate, httpClient, applicationParams);
    }

    @AfterEach
    void tearDown() throws Exception {
        httpClient.close();
        ((HttpComponentsClientHttpRequestFactory) dmStoreRestTemplate.getRequestFactory()).destroy();
        dmStore.stop();
    }

    @Test
    void gzippedDocumentIsForwardedWithMatchingEncodingHeadersWhenStreamed() throws IOException {
        final byte[] compressed = gzip(PDF);
        stubBinary(aResponse().withStatus(200)
            .withHeader("Content-Type", "application/pdf")
            .withHeader("Content-Encoding", "gzip")
            .withBody(compressed));
        final MockHttpServletResponse out = new MockHttpServletResponse();

        documentStoreClient.streamDocumentAsBinary(documentId, out, Map.of());

        assertEquals("gzip", out.getHeader("Content-Encoding"));
        assertEquals(compressed.length, Integer.parseInt(out.getHeader("Content-Length")));
        assertArrayEquals(compressed, out.getContentAsByteArray());
        assertArrayEquals(PDF, gunzip(out.getContentAsByteArray()));
    }

    @Test
    void gzippedDocumentIsForwardedWithMatchingEncodingHeadersWhenBuffered() throws IOException {
        final byte[] compressed = gzip(PDF);
        stubBinary(aResponse().withStatus(200)
            .withHeader("Content-Type", "application/pdf")
            .withHeader("Content-Encoding", "gzip")
            .withBody(compressed));

        final ResponseEntity<ByteArrayResource> response = documentStoreClient.getDocumentAsBinary(documentId);

        assertEquals("gzip", response.getHeaders().getFirst("Content-Encoding"));
        assertEquals(compressed.length, Integer.parseInt(response.getHeaders().getFirst("Content-Length")));
        assertNotNull(response.getBody());
        assertArrayEquals(PDF, gunzip(response.getBody().getByteArray()));
    }

    @Test
    void uncompressedDocumentKeepsItsContentLengthWhenStreamed() {
        stubBinary(aResponse().withStatus(200).withHeader("Content-Type", "application/pdf").withBody(PDF));
        final MockHttpServletResponse out = new MockHttpServletResponse();

        documentStoreClient.streamDocumentAsBinary(documentId, out, Map.of());

        assertNull(out.getHeader("Content-Encoding"));
        assertEquals(PDF.length, Integer.parseInt(out.getHeader("Content-Length")));
        assertArrayEquals(PDF, out.getContentAsByteArray());
    }

    @Test
    void uncompressedDocumentKeepsItsContentLengthWhenBuffered() {
        stubBinary(aResponse().withStatus(200).withHeader("Content-Type", "application/pdf").withBody(PDF));

        final ResponseEntity<ByteArrayResource> response = documentStoreClient.getDocumentAsBinary(documentId);

        assertNull(response.getHeaders().getFirst("Content-Encoding"));
        assertEquals(PDF.length, Integer.parseInt(response.getHeaders().getFirst("Content-Length")));
        assertNotNull(response.getBody());
        assertArrayEquals(PDF, response.getBody().getByteArray());
    }

    @Test
    void rangedRequestKeepsContentRangeAndContentLengthWhenStreamed() {
        final byte[] firstTen = Arrays.copyOfRange(PDF, 0, 10);
        dmStore.stubFor(get(urlPathEqualTo("/documents/" + documentId + "/binary"))
            .withHeader("range", equalTo("bytes=0-9"))
            .willReturn(aResponse().withStatus(206)
                .withHeader("Content-Type", "application/pdf")
                .withHeader("Content-Range", "bytes 0-9/" + PDF.length)
                .withBody(firstTen)));
        final MockHttpServletResponse out = new MockHttpServletResponse();

        documentStoreClient.streamDocumentAsBinary(documentId, out, Map.of("Range", "bytes=0-9"));

        assertEquals(206, out.getStatus());
        assertEquals("bytes 0-9/" + PDF.length, out.getHeader("Content-Range"));
        assertEquals(10, Integer.parseInt(out.getHeader("Content-Length")));
        assertArrayEquals(firstTen, out.getContentAsByteArray());
    }

    @Test
    void hopByHopHeadersAreNotForwardedWhenStreamed() {
        stubBinary(hopByHopResponse());
        final MockHttpServletResponse out = new MockHttpServletResponse();

        documentStoreClient.streamDocumentAsBinary(documentId, out, Map.of());

        assertNoHopByHopHeaders(out::getHeader);
        assertEquals("kept", out.getHeader("X-Document-Header"));
        assertEquals("kept", out.getHeader("Proxy-Status"));
        assertArrayEquals(PDF, out.getContentAsByteArray());
    }

    @Test
    void hopByHopHeadersAreNotForwardedWhenBuffered() {
        stubBinary(hopByHopResponse());

        final ResponseEntity<ByteArrayResource> response = documentStoreClient.getDocumentAsBinary(documentId);

        assertNoHopByHopHeaders(name -> response.getHeaders().getFirst(name));
        assertEquals("kept", response.getHeaders().getFirst("X-Document-Header"));
        assertEquals("kept", response.getHeaders().getFirst("Proxy-Status"));
    }

    private ResponseDefinitionBuilder hopByHopResponse() {
        return aResponse().withStatus(200)
            .withHeader("Content-Type", "application/pdf")
            .withHeader("Keep-Alive", "timeout=5")
            .withHeader("Proxy-Authenticate", "Basic")
            .withHeader("Trailer", "X-Checksum")
            .withHeader("Upgrade", "h2c")
            .withHeader("TE", "trailers")
            .withHeader("Connection", "X-Named-By-Connection")
            .withHeader("X-Named-By-Connection", "drop me")
            .withHeader("X-Document-Header", "kept")
            .withHeader("Proxy-Status", "kept")
            .withBody(PDF);
    }

    private void assertNoHopByHopHeaders(final Function<String, String> header) {
        for (String name : List.of("Connection", "Keep-Alive", "Proxy-Authenticate", "Trailer", "Upgrade", "TE",
                                   "Transfer-Encoding", "X-Named-By-Connection")) {
            assertNull(header.apply(name), name + " must not be forwarded");
        }
    }

    private void stubBinary(final ResponseDefinitionBuilder response) {
        dmStore.stubFor(get(urlPathEqualTo("/documents/" + documentId + "/binary")).willReturn(response));
    }

    private static byte[] gzip(final byte[] content) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(content);
        }
        return bytes.toByteArray();
    }

    private static byte[] gunzip(final byte[] content) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(content))) {
            return gzip.readAllBytes();
        }
    }
}
