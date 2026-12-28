package hu.infokristaly.webencarta;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "uploaded_file")
public class UploadedFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String clientSessionId;

    @Column(nullable = false)
    private String originalFileName;

    @Column(nullable = false)
    private String encryptedFileName;

    @Column(nullable = false)
    private long fileSize;

    @Column(length = 64)
    private String clientIp;

    private LocalDateTime uploadedAt = LocalDateTime.now();

    protected UploadedFile() {
    }

    public UploadedFile(
            String clientSessionId,
            String originalFileName,
            String encryptedFileName,
            long fileSize,
            String clientIp
    ) {
        this.clientSessionId = clientSessionId;
        this.originalFileName = originalFileName;
        this.encryptedFileName = encryptedFileName;
        this.fileSize = fileSize;
        this.clientIp = clientIp;
    }

    public Long getId() {
        return id;
    }

    public String getClientSessionId() {
        return clientSessionId;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public String getEncryptedFileName() {
        return encryptedFileName;
    }

    public long getFileSize() {
        return fileSize;
    }

    public String getClientIp() {
        return clientIp;
    }

    public LocalDateTime getUploadedAt() {
        return uploadedAt;
    }
}
