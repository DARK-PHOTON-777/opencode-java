package opencode.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ArtifactTest {
    @ParameterizedTest
    @DisplayName("artifactKind")
    @CsvSource({
        "shot.PNG,image", "logo.svg,svg", "song.mp3,audio", "demo.mp4,video", "clip.webm,video", "paper.pdf,pdf",
        "out/index.html,html", "README.md,markdown", "flow.mmd,mermaid", "data.csv,table", "data.tsv,table",
        "Inter.woff2,font", "report.docx,document", "budget.XLSX,spreadsheet", "deck.pptx,presentation",
        "legacy.doc,text", "src/app.ts,text", "Makefile,text", ".env,text", "archive.tar.gz,text"
    })
    void classifies(String path, String kind) {
        assertEquals(kind, Artifact.artifactKind(path).toString(), "classifies " + path + " as " + kind);
    }
}
