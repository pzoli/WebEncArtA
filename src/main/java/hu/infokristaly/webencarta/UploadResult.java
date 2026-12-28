package hu.infokristaly.webencarta;

public record UploadResult(
        String originalFileName,
        String storedFileName,
        long size
) {}