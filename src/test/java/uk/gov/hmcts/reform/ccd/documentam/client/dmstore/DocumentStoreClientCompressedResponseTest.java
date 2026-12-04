package uk.gov.hmcts.reform.ccd.documentam.client.dmstore;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.client.RestTemplate;
import uk.gov.hmcts.reform.ccd.documentam.ApplicationParams;
import uk.gov.hmcts.reform.ccd.documentam.security.SecurityUtils;
import uk.gov.hmcts.reform.idam.client.models.UserInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Uses an HTTP client with default settings, which advertises gzip and transparently decodes it, against a
 * dm-store stub that really compresses its response.
 */
class DocumentStoreClientCompressedResponseTest {

    private static final byte[] PDF = "%PDF-1.7 readable document content".getBytes(StandardCharsets.US_ASCII);

    private WireMockServer dmStore;
    private CloseableHttpClient httpClient;
    private DocumentStoreClient documentStoreClient;
    private UUID documentId;

    @BeforeEach
    void setUp() throws IOException {
        documentId = UUID.randomUUID();
        dmStore = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        dmStore.start();
        dmStore.stubFor(get(urlPathEqualTo("/documents/" + documentId + "/binary"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/pdf")
                .withHeader("Content-Encoding", "gzip")
                .withHeader("Content-MD5", "abc")
                .withHeader("OriginalFileName", "doc.pdf")
                .withBody(gzip(PDF))));

        final SecurityUtils securityUtils = mock(SecurityUtils.class);
        when(securityUtils.serviceAuthorizationHeaders()).thenReturn(new HttpHeaders());
        when(securityUtils.getUserInfo()).thenReturn(UserInfo.builder().uid("123").build());
        final ApplicationParams applicationParams = mock(ApplicationParams.class);
        when(applicationParams.getDocumentURL()).thenReturn(dmStore.baseUrl());
        when(applicationParams.getClientRequestHeadersToForward()).thenReturn(List.of());

        httpClient = HttpClients.createDefault();
        final RestTemplate restTemplate = new RestTemplate(new HttpComponentsClientHttpRequestFactory(httpClient));
        documentStoreClient = new DocumentStoreClient(securityUtils, restTemplate, httpClient, applicationParams);
    }

    @AfterEach
    void tearDown() throws IOException {
        httpClient.close();
        dmStore.stop();
    }

    @Test
    void streamedBinaryDoesNotCarryEncodingHeadersOfTheCompressedResponse() {
        final MockHttpServletResponse out = new MockHttpServletResponse();

        documentStoreClient.streamDocumentAsBinary(documentId, out, Map.of());

        assertEquals(200, out.getStatus());
        assertNull(out.getHeader("Content-Encoding"));
        assertNull(out.getHeader("Content-MD5"));
        final String contentLength = out.getHeader("Content-Length");
        if (contentLength != null) {
            assertEquals(PDF.length, Integer.parseInt(contentLength));
        }
        assertEquals("application/pdf", out.getHeader("Content-Type"));
        assertEquals("doc.pdf", out.getHeader("OriginalFileName"));
        assertArrayEquals(PDF, out.getContentAsByteArray());
    }

    @Test
    void bufferedBinaryDoesNotCarryEncodingHeadersOfTheCompressedResponse() {
        final ResponseEntity<ByteArrayResource> response = documentStoreClient.getDocumentAsBinary(documentId);

        final HttpHeaders headers = response.getHeaders();
        assertNull(headers.getFirst("Content-Encoding"));
        assertNull(headers.getFirst("Content-MD5"));
        assertNull(headers.getFirst("Content-Length"));
        assertEquals("doc.pdf", headers.getFirst("OriginalFileName"));
        assertNotNull(response.getBody());
        assertArrayEquals(PDF, response.getBody().getByteArray());
    }

    private static byte[] gzip(final byte[] content) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(content);
        }
        return bytes.toByteArray();
    }
}
