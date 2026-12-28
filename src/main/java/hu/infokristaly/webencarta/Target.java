package hu.infokristaly.webencarta;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "targets")
public class Target {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sessionID", nullable = false)
    private String sessionId;

    @Column(nullable = false)
    private String email;

    private LocalDateTime downloadedAt;

    protected Target() {
    }

    public Target(String sessionId, String email) {
        this.sessionId = sessionId;
        this.email = email;
    }

    public Long getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getEmail() {
        return email;
    }

    public LocalDateTime getDownloadedAt() {
        return downloadedAt;
    }
}
