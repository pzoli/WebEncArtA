package hu.infokristaly.webencarta;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EncryptedUploadControllerTest {
    @Test
    void invalidCaptchaIsRejectedBeforeTheFilePartIsProcessed() {
        AtomicReference<String> receivedToken = new AtomicReference<>();
        AtomicBoolean filePartOpened = new AtomicBoolean();
        GoogleRecaptchaVerifier verifier = verifier(token -> {
            receivedToken.set(token);
            return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
        });
        EncryptedUploadController controller = controller(verifier);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.uploadAndEncrypt(request("invalid-token", filePartOpened), exchange()).block()
        );

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatusCode());
        assertEquals("invalid-token", receivedToken.get());
        assertFalse(filePartOpened.get());
    }

    @Test
    void filePartWithoutCaptchaIsRejected() {
        AtomicBoolean verifierCalled = new AtomicBoolean();
        AtomicBoolean filePartOpened = new AtomicBoolean();
        GoogleRecaptchaVerifier verifier = verifier(token -> {
            verifierCalled.set(true);
            return Mono.empty();
        });
        EncryptedUploadController controller = controller(verifier);
        Flux<PartEvent> request = filePart(filePartOpened);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.uploadAndEncrypt(request, exchange()).block()
        );

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatusCode());
        assertFalse(verifierCalled.get());
    }

    @Test
    void uploadMetadataIsSavedWithTheClientSessionAndFileDetails() {
        AtomicBoolean filePartOpened = new AtomicBoolean();
        GoogleRecaptchaVerifier verifier = verifier(token -> Mono.empty());
        UploadedFileRepository repository = mock(UploadedFileRepository.class);
        TargetRepository targetRepository = mock(TargetRepository.class);
        EncryptedUploadController controller = controller(verifier, repository, targetRepository);
        LocalDateTime uploadStartedAt = LocalDateTime.now();

        Flux<PartEvent> request = Flux.concat(
                FormPartEvent.create("userpassword", "test").map(event -> (PartEvent) event),
                FormPartEvent.create("userId", "user123").map(event -> (PartEvent) event),
                FormPartEvent.create("targetemail", "target@example.com").map(event -> (PartEvent) event),
                FormPartEvent.create("description", "test-description").map(event -> (PartEvent) event),
                FormPartEvent.create("g-recaptcha-response", "valid-token").map(event -> (PartEvent) event),
                filePart(filePartOpened)
        );

        java.util.List<UploadResult> results = controller.uploadAndEncrypt(request, exchange()).block();

        assertEquals(1, results.size());
        assertEquals("test.txt", results.get(0).originalFileName());
        assertEquals(9, results.get(0).size());
        org.mockito.ArgumentCaptor<UploadedFile> savedUpload = org.mockito.ArgumentCaptor.forClass(UploadedFile.class);
        verify(repository).save(savedUpload.capture());
        assertEquals("client-session-123", savedUpload.getValue().getClientSessionId());
        assertEquals("test.txt", savedUpload.getValue().getOriginalFileName());
        assertTrue(savedUpload.getValue().getEncryptedFileName().endsWith(".enc"));
        assertEquals(9, savedUpload.getValue().getFileSize());
        assertEquals("203.0.113.42", savedUpload.getValue().getClientIp());
        assertFalse(savedUpload.getValue().getUploadedAt().isBefore(uploadStartedAt));
        assertFalse(savedUpload.getValue().getUploadedAt().isAfter(LocalDateTime.now()));

        org.mockito.ArgumentCaptor<java.util.List<Target>> savedTargets =
                org.mockito.ArgumentCaptor.captor();
        verify(targetRepository).saveAll(savedTargets.capture());
        assertEquals(1, savedTargets.getValue().size());
        assertEquals("client-session-123", savedTargets.getValue().get(0).getSessionId());
        assertEquals("target@example.com", savedTargets.getValue().get(0).getEmail());
        assertNull(savedTargets.getValue().get(0).getDownloadedAt());

        String base64Key = Base64.getEncoder().encodeToString(new byte[16]);
        when(repository.findByEncryptedFileName(savedUpload.getValue().getEncryptedFileName()))
                .thenReturn(Optional.of(savedUpload.getValue()));
        EncryptedDownloadController downloadController = new EncryptedDownloadController(base64Key, repository);
        var response = downloadController.downloadDecrypted(results.get(0).storedFileName(), null, "test").block();
        ContentDisposition contentDisposition = ContentDisposition.parse(
                response.getHeaders().getFirst("Content-Disposition")
        );
        assertEquals("test.txt", contentDisposition.getFilename());
        DataBuffer downloadedData = DataBufferUtils.join(response.getBody()).block();
        try {
            byte[] downloadedBytes = new byte[downloadedData.readableByteCount()];
            downloadedData.read(downloadedBytes);
            assertEquals("file-data", new String(downloadedBytes, StandardCharsets.UTF_8));
        } finally {
            DataBufferUtils.release(downloadedData);
            try {
                Files.deleteIfExists(Path.of("/var/app/encrypted-uploads", results.get(0).storedFileName()));
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Test
    void sessionIdIsNotRotatedBetweenUploads() {
        WebSession session = mock(WebSession.class);
        ServerWebExchange exchange = exchange(session);
        EncryptedUploadController controller = controller(verifier(token -> Mono.empty()));
        Flux<PartEvent> request = FormPartEvent.create("g-recaptcha-response", "valid-token")
                .map(event -> (PartEvent) event)
                .flux();

        assertThrows(IllegalArgumentException.class,
                () -> controller.uploadAndEncrypt(request, exchange).block());
        assertThrows(IllegalArgumentException.class,
                () -> controller.uploadAndEncrypt(request, exchange).block());

        verify(session, never()).changeSessionId();
        verify(session, times(2)).start();
    }

    private static GoogleRecaptchaVerifier verifier(java.util.function.Function<String, Mono<Void>> verification) {
        return new GoogleRecaptchaVerifier("test-secret") {
            @Override
            public Mono<Void> verify(String token) {
                return verification.apply(token);
            }
        };
    }

    private static EncryptedUploadController controller(GoogleRecaptchaVerifier verifier) {
        return controller(verifier, mock(UploadedFileRepository.class), mock(TargetRepository.class));
    }

    private static EncryptedUploadController controller(
            GoogleRecaptchaVerifier verifier,
            UploadedFileRepository repository,
            TargetRepository targetRepository
    ) {
        String encryptionKey = Base64.getEncoder().encodeToString(new byte[16]);
        return new EncryptedUploadController(encryptionKey, verifier, repository, targetRepository);
    }

    private static ServerWebExchange exchange() {
        return exchange(mock(WebSession.class));
    }

    private static ServerWebExchange exchange(WebSession session) {
        Map<String, Object> attributes = new HashMap<>();
        when(session.getAttributes()).thenReturn(attributes);
        when(session.getId()).thenReturn("client-session-123");
        when(session.changeSessionId()).thenReturn(Mono.empty());
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getRemoteAddress()).thenReturn(new InetSocketAddress("203.0.113.42", 43210));
        when(exchange.getRequest()).thenReturn(request);
        when(exchange.getSession()).thenReturn(Mono.just(session));
        return exchange;
    }

    private static Flux<PartEvent> request(String token, AtomicBoolean filePartOpened) {
        return Flux.concat(
                FormPartEvent.create("g-recaptcha-response", token).map(event -> (PartEvent) event),
                filePart(filePartOpened)
        );
    }

    private static Flux<PartEvent> filePart(AtomicBoolean filePartOpened) {
        return Flux.defer(() -> {
            filePartOpened.set(true);
            return FilePartEvent.create(
                    "file",
                    "test.txt",
                    MediaType.TEXT_PLAIN,
                    Flux.just(DefaultDataBufferFactory.sharedInstance.wrap("file-data".getBytes(StandardCharsets.UTF_8)))
            ).map(event -> (PartEvent) event);
        });
    }
}
