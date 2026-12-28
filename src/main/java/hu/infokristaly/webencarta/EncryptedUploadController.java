package hu.infokristaly.webencarta;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;

@RestController
public class EncryptedUploadController {

    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private final Path storageDir;
    private final String base64SecretKeyExtension;
    private final GoogleRecaptchaVerifier recaptchaVerifier;
    private final UploadedFileRepository uploadedFileRepository;
    private final TargetRepository targetRepository;

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(EncryptedUploadController.class);

    public EncryptedUploadController(
            @Value("${FILE_ENC_KEY_BASE64}") String keyBase64,
            GoogleRecaptchaVerifier recaptchaVerifier,
            UploadedFileRepository uploadedFileRepository,
            TargetRepository targetRepository
    ) {
        this.storageDir = Path.of("/var/app/encrypted-uploads").toAbsolutePath().normalize();
        if (keyBase64 == null || keyBase64.isBlank()) {
            throw new IllegalArgumentException("A FILE_ENC_KEY_BASE64 környezeti változó hiányzik!");
        }
        this.base64SecretKeyExtension = keyBase64;
        this.recaptchaVerifier = recaptchaVerifier;
        this.uploadedFileRepository = uploadedFileRepository;
        this.targetRepository = targetRepository;
    }

    @PostMapping(value = {"/upload", "/api/upload"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<List<UploadResult>> uploadAndEncrypt(
            @RequestBody Flux<PartEvent> allPartEvents,
            ServerWebExchange exchange
    ) {
        AtomicBoolean captchaVerified = new AtomicBoolean(false);
        AtomicReference<List<String>> emailsRef = new AtomicReference<>(new ArrayList<>());
        AtomicReference<SecretKey> uploadSecretKey = new AtomicReference<>(
                EncryptionKeyFactory.fromPassword(base64SecretKeyExtension, "")
        );
        String clientIp = getClientIp(exchange);
        return exchange.getSession()
                .doOnNext(session -> {
                    session.getAttributes().put("uploadSessionActive", Boolean.TRUE);
                    session.start();
                })
                .flatMap(session -> allPartEvents
                .windowUntil(PartEvent::isLast)
                .concatMap(partEvents -> partEvents.switchOnFirst((signal, events) -> {
                    if (!signal.hasValue()) {
                        return Mono.empty();
                    }
                    PartEvent first = signal.get();
                    if (first instanceof FormPartEvent formEvent) {
                        String name = formEvent.name();
                        if ("userpassword".equals(name)) {
                            uploadSecretKey.set(EncryptionKeyFactory.fromPassword(
                                    base64SecretKeyExtension,
                                    formEvent.value()
                            ));
                        } else if ("targetemail".equals(name)) {
                            emailsRef.get().add(formEvent.value());
                        }

                        if (!"g-recaptcha-response".equals(name)) {
                            return releasePart(events);
                        }
                        if (captchaVerified.get()) {
                            return releasePart(events).then(Mono.error(new ResponseStatusException(
                                    BAD_REQUEST,
                                    "Többször megadott reCAPTCHA token"
                            )));
                        }
                        return events.doOnNext(event -> DataBufferUtils.release(event.content()))
                                .then(recaptchaVerifier.verify(formEvent.value()))
                                .then(Mono.fromRunnable(() -> captchaVerified.set(true)))
                                .then(Mono.<UploadResult>empty());
                    }
                    if (first instanceof FilePartEvent fileEvent) {
                        if (!captchaVerified.get()) {
                            return releasePart(events).then(Mono.error(new ResponseStatusException(
                                    FORBIDDEN,
                                    "A fájlfeltöltéshez előbb sikeres reCAPTCHA ellenőrzés szükséges"
                            )));
                        }
                        String originalFileName = fileEvent.filename();
                        String storedFileName = UUID.randomUUID() + ".enc";
                        Path targetFile = storageDir.resolve(storedFileName);
                        AtomicLong totalBytes = new AtomicLong(0);

                        // 1. Szinkron beolvasás byte[]-ba és azonnali felszabadítás (még a szálváltás előtt!)
                        Flux<byte[]> chunks = events.mapNotNull(partEvent -> {
                            DataBuffer buffer = partEvent.content();
                            try {
                                int readable = buffer.readableByteCount();
                                if (readable == 0) {
                                    return null;
                                }
                                byte[] bytes = new byte[readable];
                                buffer.read(bytes);
                                totalBytes.addAndGet(bytes.length);
                                return bytes;
                            } finally {
                                DataBufferUtils.release(buffer);
                            }
                        });

                        // 2. Titkosítás és lemezre írás már sima byte[] chunkokkal
                        return encryptAndSaveStream(chunks, targetFile, uploadSecretKey.get())
                                .then(Mono.fromCallable(() -> uploadedFileRepository.save(new UploadedFile(
                                                session.getId(),
                                                originalFileName,
                                                storedFileName,
                                                totalBytes.get(),
                                                clientIp
                                        )))
                                        .subscribeOn(Schedulers.boundedElastic()))
                                .then(Mono.fromSupplier(() -> new UploadResult(
                                        originalFileName,
                                        storedFileName,
                                        totalBytes.get()
                                )));
                    }
                    return releasePart(events);
                }), 1).collectList()
                .flatMap(results -> {
                    if (results.isEmpty()) {
                        return Mono.error(new IllegalArgumentException("Nem érkezett fájl"));
                    }
                    List<UploadResult> updatedResults = results.stream()
                            .map(r -> new UploadResult(r.originalFileName(), r.storedFileName(), r.size()))
                            .toList();
                    List<Target> targets = emailsRef.get().stream()
                            .map(email -> new Target(session.getId(), email))
                            .toList();
                    if (targets.isEmpty()) {
                        return Mono.just(updatedResults);
                    }
                    return Mono.fromCallable(() -> targetRepository.saveAll(targets))
                            .subscribeOn(Schedulers.boundedElastic())
                            .thenReturn(updatedResults);
                }));
    }

    private String getClientIp(ServerWebExchange exchange) {
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        if (remoteAddress == null) {
            return null;
        }
        InetAddress address = remoteAddress.getAddress();
        return address != null ? address.getHostAddress() : remoteAddress.getHostString();
    }

    private Mono<UploadResult> releasePart(Flux<PartEvent> events) {
        return events.doOnNext(event -> DataBufferUtils.release(event.content())).then(Mono.empty());
    }

    private Mono<Void> encryptAndSaveStream(Flux<byte[]> chunks, Path targetFile, SecretKey uploadSecretKey) {
        return Mono.<Void>defer(() -> {
            byte[] iv = new byte[GCM_IV_LENGTH];
            SECURE_RANDOM.nextBytes(iv);

            Cipher cipher;
            OutputStream out;
            try {
                Files.createDirectories(targetFile.getParent());
                cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, uploadSecretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                out = Files.newOutputStream(targetFile);
                out.write(iv);
            } catch (Exception e) {
                return Mono.<Void>error(e);
            }

            return chunks
                    .publishOn(Schedulers.boundedElastic())
                    .doOnNext(chunk -> {
                        try {
                            byte[] encrypted = cipher.update(chunk);
                            if (encrypted != null && encrypted.length > 0) {
                                out.write(encrypted);
                            }
                        } catch (IOException e) {
                            throw new RuntimeException("Írási hiba", e);
                        }
                    })
                    .then(Mono.<Void>fromRunnable(() -> {
                        try {
                            byte[] finalBlock = cipher.doFinal();
                            if (finalBlock != null && finalBlock.length > 0) {
                                out.write(finalBlock);
                            }
                        } catch (Exception e) {
                            throw new RuntimeException("Titkosítás lezárási hiba", e);
                        }
                    }))
                    .doFinally(signalType -> {
                        try {
                            out.close();
                        } catch (IOException ignored) {}
                        if (signalType != reactor.core.publisher.SignalType.ON_COMPLETE) {
                            try {
                                Files.deleteIfExists(targetFile);
                            } catch (IOException ignored) {}
                        }
                    });
        });
    }
}