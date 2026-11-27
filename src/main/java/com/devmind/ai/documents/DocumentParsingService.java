package com.devmind.ai.documents;

import com.devmind.ai.common.InvalidDocumentException;
import com.devmind.ai.config.IngestionProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

@Component
public class DocumentParsingService {
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "md", "markdown", "txt", "java", "kt", "kts", "py", "js", "ts", "tsx", "jsx", "json",
            "yaml", "yml", "xml", "sql", "sh", "properties", "gradle", "html", "css", "c", "cpp",
            "h", "hpp", "cs", "go", "rs", "rb", "php", "toml"
    );

    private final long maxFileSize;

    public DocumentParsingService(IngestionProperties properties) {
        this.maxFileSize = properties.maxFileSize();
    }

    public ParsedDocument parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidDocumentException("File must not be empty");
        }
        if (file.getSize() > maxFileSize) {
            throw new InvalidDocumentException("File exceeds the configured upload limit");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String extension = extension(filename);
        if (!extension.equals("pdf") && !TEXT_EXTENSIONS.contains(extension)) {
            throw new InvalidDocumentException("Unsupported file type: ." + extension);
        }
        try (InputStream inputStream = file.getInputStream()) {
            byte[] bytes = inputStream.readAllBytes();
            if (bytes.length > maxFileSize) {
                throw new InvalidDocumentException("File exceeds the configured upload limit");
            }
            String text = extension.equals("pdf") ? extractPdf(bytes) : extractText(bytes);
            if (text.isBlank()) {
                throw new InvalidDocumentException("No readable text was found in the document");
            }
            return new ParsedDocument(filename, file.getContentType(), text);
        } catch (IOException ex) {
            throw new InvalidDocumentException("The document could not be read");
        }
    }

    private String extractText(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            if (text.indexOf('\u0000') >= 0) {
                throw new InvalidDocumentException("The file does not contain valid UTF-8 text");
            }
            return text;
        } catch (CharacterCodingException ex) {
            throw new InvalidDocumentException("Text files must use valid UTF-8 encoding");
        }
    }

    private String extractPdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new InvalidDocumentException("Encrypted PDFs are not supported");
            }
            return new PDFTextStripper().getText(document);
        } catch (IOException ex) {
            throw new InvalidDocumentException("The PDF could not be parsed");
        }
    }

    private String safeFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new InvalidDocumentException("File name is required");
        }
        String normalized = originalFilename.replace('\\', '/');
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1).strip();
        if (filename.isEmpty() || filename.length() > 255) {
            throw new InvalidDocumentException("File name is invalid");
        }
        return filename;
    }

    private String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    public record ParsedDocument(String filename, String contentType, String text) {
        public String effectiveContentType() {
            return contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
        }
    }
}
