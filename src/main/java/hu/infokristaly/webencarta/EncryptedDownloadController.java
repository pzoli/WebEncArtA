package hu.infokristaly.webencarta;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

@RestController
public class EncryptedDownloadController {

    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int CHUNK_SIZE = 64 * 1024; // 64 KB-os blokkok

    private final Path storageDir;
    private final String base64SecretKey;
    private final UploadedFileRepository uploadedFileRepository;

    public EncryptedDownloadController(
            @Value("${FILE_ENC_KEY_BASE64}") String keyBase64,
            UploadedFileRepository uploadedFileRepository
    ) {
        this.storageDir = Path.of("/var/app/encrypted-uploads").toAbsolutePath().normalize();
        if (keyBase64 == null || keyBase64.isBlank()) {
            throw new IllegalArgumentException("A FILE_ENC_KEY_BASE64 környezeti változó hiányzik!");
        }
        this.base64SecretKey = keyBase64;
        this.uploadedFileRepository = uploadedFileRepository;
    }

    @GetMapping("/download/{fileName}")
    public Mono<ResponseEntity<Flux<DataBuffer>>> downloadDecrypted(
            @PathVariable String fileName,
            @RequestHeader(name = "X-User-Password", required = false) String passwordHeader,
            @RequestParam(name = "userpassword", required = false) String passwordParameter
    ) {
        // Path traversal védelem: ne lehessen ../ útvonalakkal kilépni a mappából
        Path targetFile = storageDir.resolve(fileName).normalize();
        if (!targetFile.startsWith(storageDir) || !Files.isRegularFile(targetFile)) {
            return Mono.just(ResponseEntity.notFound().build());
        }

        String userPassword = passwordHeader != null
                ? passwordHeader
                : passwordParameter != null ? passwordParameter : "";
        SecretKey secretKey = EncryptionKeyFactory.fromPassword(base64SecretKey, userPassword);

        return Mono.fromCallable(() -> uploadedFileRepository.findByEncryptedFileName(fileName))
                .subscribeOn(Schedulers.boundedElastic())
                .map(uploadedFile -> uploadedFile
                        .<ResponseEntity<Flux<DataBuffer>>>map(metadata -> {
                            ContentDisposition contentDisposition = ContentDisposition.attachment()
                                    .filename(metadata.getOriginalFileName(), StandardCharsets.UTF_8)
                                    .build();
                            Flux<DataBuffer> decryptedStream = createDecryptedStream(targetFile, secretKey);
                            return ResponseEntity.ok()
                                    .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition.toString())
                                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                                    .body(decryptedStream);
                        })
                        .orElseGet(() -> ResponseEntity.notFound().build()));
    }

    private Flux<DataBuffer> createDecryptedStream(Path targetFile, SecretKey secretKey) {
        return Flux.using(
                // 1. Erőforrás megnyitása, IV beolvasása és Cipher inicializálása
                () -> {
                    InputStream in = Files.newInputStream(targetFile);
                    byte[] iv = in.readNBytes(GCM_IV_LENGTH);
                    if (iv.length < GCM_IV_LENGTH) {
                        in.close();
                        throw new IOException("Érvénytelen titkosított fájl: hiányzó IV");
                    }
                    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                    return new DecryptState(in, cipher, new byte[CHUNK_SIZE]);
                },
                // 2. Chunkonkénti beolvasás és visszafejtés
                state -> Flux.<DataBuffer>generate(sink -> {
                    try {
                        while (true) {
                            if (state.finished) {
                                sink.complete();
                                return;
                            }
                            int bytesRead = state.in.read(state.buffer);
                            if (bytesRead == -1) {
                                state.finished = true;
                                byte[] finalBytes = state.cipher.doFinal();
                                if (finalBytes != null && finalBytes.length > 0) {
                                    sink.next(DefaultDataBufferFactory.sharedInstance.wrap(finalBytes));
                                } else {
                                    sink.complete();
                                }
                                return;
                            }
                            byte[] decrypted = state.cipher.update(state.buffer, 0, bytesRead);
                            if (decrypted != null && decrypted.length > 0) {
                                sink.next(DefaultDataBufferFactory.sharedInstance.wrap(decrypted));
                                return;
                            }
                            // Ha decrypted üres (AES/GCM pufferel), tovább olvassuk a következő blokkot
                        }
                    } catch (Exception e) {
                        sink.error(e);
                    }
                }),                // 3. InputStream biztos lezárása befejezéskor, hibánál vagy megszakításkor
                state -> {
                    try {
                        state.in.close();
                    } catch (IOException ignored) {}
                }
        ).subscribeOn(Schedulers.boundedElastic());
    }

    private static final class DecryptState {
        final InputStream in;
        final Cipher cipher;
        final byte[] buffer;
        boolean finished = false;

        DecryptState(InputStream in, Cipher cipher, byte[] buffer) {
            this.in = in;
            this.cipher = cipher;
            this.buffer = buffer;
        }
    }
}