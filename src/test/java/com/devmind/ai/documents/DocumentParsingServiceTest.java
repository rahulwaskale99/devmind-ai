package com.devmind.ai.documents;

import com.devmind.ai.common.InvalidDocumentException;
import com.devmind.ai.config.IngestionProperties;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentParsingServiceTest {
    private final DocumentParsingService service = new DocumentParsingService(
            new IngestionProperties(1200, 200, 32, 4096));

    @Test
    void parsesUtf8Markdown() {
        MockMultipartFile file = new MockMultipartFile("file", "security.md", "text/markdown",
                "# Security\nJWT authentication is required.".getBytes(StandardCharsets.UTF_8));

        assertThat(service.parse(file).text()).contains("JWT authentication");
    }

    @Test
    void extractsTextFromPdf() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText("JWT authentication PDF");
                content.endText();
            }
            document.save(output);
        }
        MockMultipartFile file = new MockMultipartFile("file", "security.pdf", "application/pdf", output.toByteArray());

        assertThat(service.parse(file).text()).contains("JWT authentication PDF");
    }

    @Test
    void rejectsUnsupportedAndInvalidTextFiles() {
        MockMultipartFile unsupported = new MockMultipartFile("file", "binary.exe", "application/octet-stream", new byte[]{1});
        MockMultipartFile invalidUtf8 = new MockMultipartFile("file", "bad.txt", "text/plain", new byte[]{(byte) 0xC3, 0x28});

        assertThatThrownBy(() -> service.parse(unsupported)).isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(() -> service.parse(invalidUtf8)).isInstanceOf(InvalidDocumentException.class);
    }
}
