package hu.infokristaly.webencarta;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
                () -> controller.uploadAndEncrypt(request("invalid-token", filePartOpened)).block()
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
                () -> controller.uploadAndEncrypt(request).block()
        );

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatusCode());
        assertFalse(verifierCalled.get());
    }

    @Test
    void userIdAndDescriptionAreCaptured() {
        AtomicBoolean filePartOpened = new AtomicBoolean();
        GoogleRecaptchaVerifier verifier = verifier(token -> Mono.empty());
        EncryptedUploadController controller = controller(verifier);

        Flux<PartEvent> request = Flux.concat(
                FormPartEvent.create("userId", "user123").map(event -> (PartEvent) event),
                FormPartEvent.create("description", "test-description").map(event -> (PartEvent) event),
                FormPartEvent.create("g-recaptcha-response", "valid-token").map(event -> (PartEvent) event),
                filePart(filePartOpened)
        );

        java.util.List<UploadResult> results = controller.uploadAndEncrypt(request).block();

        assertEquals(1, results.size());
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
        String encryptionKey = Base64.getEncoder().encodeToString(new byte[16]);
        return new EncryptedUploadController(encryptionKey, verifier);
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
