package hu.infokristaly.webencarta;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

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

    protected UploadedFile() {
    }

    public UploadedFile(String clientSessionId, String originalFileName, String encryptedFileName, long fileSize) {
        this.clientSessionId = clientSessionId;
        this.originalFileName = originalFileName;
        this.encryptedFileName = encryptedFileName;
        this.fileSize = fileSize;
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
}
