package com.modulyard.platform.internal.reports;

import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.ReportFiles;
import com.modulyard.platform.reports.ReportRunner;
import com.modulyard.platform.reports.ReportRunner.Made;
import com.modulyard.platform.reports.ReportRunner.View;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every module's reports, on screen, as a spreadsheet and as a PDF. */
@RestController
@RequestMapping("/api/reports")
class ReportController {

    private static final int MOST_ROWS_ON_SCREEN = 5_000;

    record Shown(String title, Map<String, Object> answers, Report.Result result, boolean cut, OffsetDateTime madeAt) {}

    private final ReportRunner reports;
    private final ReportFiles files;

    ReportController(ReportRunner reports, ReportFiles files) {
        this.reports = reports;
        this.files = files;
    }

    @GetMapping
    List<View> all() { return reports.all(); }

    @GetMapping("/{key}")
    Shown view(@PathVariable String key, @RequestParam Map<String, String> given) {
        var made = reports.make(key, given);
        var r = made.result();
        boolean cut = r.rows().size() > MOST_ROWS_ON_SCREEN;
        return new Shown(made.title(), made.answers(), cut ? new Report.Result(r.columns(), r.rows().subList(0, MOST_ROWS_ON_SCREEN), r.note(), r.problem()) : r, cut, made.madeAt());
    }

    @GetMapping("/{key}/file")
    ResponseEntity<byte[]> file(@PathVariable String key, @RequestParam Map<String, String> given) {
        var made = reports.make(key, given);
        boolean excel = !"csv".equals(given.get("format"));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header(HttpHeaders.CONTENT_DISPOSITION, name(made, excel ? ".xlsx" : ".csv", ContentDisposition.attachment())).body(files.table(made.result(), excel));
    }

    private static String name(Made made, String end, ContentDisposition.Builder kind) {
        return kind.filename(made.title() + end, StandardCharsets.UTF_8).build().toString();
    }

    @GetMapping("/{key}/print")
    ResponseEntity<byte[]> print(@PathVariable String key, @RequestParam Map<String, String> given) {
        var made = reports.make(key, given);
        var dates = Stream.of("from", "to", "on").map(made.answers()::get).filter(LocalDate.class::isInstance).map(LocalDate.class::cast).toList();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, name(made, ".pdf", ContentDisposition.inline())).body(files.pdf(made.title(), dates, made.result()));
    }
}
