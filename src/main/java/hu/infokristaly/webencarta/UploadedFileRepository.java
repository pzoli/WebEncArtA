package hu.infokristaly.webencarta;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UploadedFileRepository extends JpaRepository<UploadedFile, Long> {
    Optional<UploadedFile> findByEncryptedFileName(String encryptedFileName);
}
