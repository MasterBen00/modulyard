package com.modulyard.platform.internal.print;

import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import java.util.Base64;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The top and bottom of everything printed: logo, colours and the company's details. */
@Component
public class Letterhead {

    private final DSLContext db;

    Letterhead(DSLContext db) {
        this.db = db;
    }

    /** Escapes what it is given. Needs a transaction. */
    public String top(Company c, String title, String under) {
        var logo = db.fetchSingle("SELECT logo, logo_type FROM platform.company WHERE id = ?::uuid", Actor.current().companyId());
        var out = new StringBuilder("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><style>" + CSS.replace("BRAND", c.brandColor()) + "</style><body class=\"" + c.printLayout() + "\"><header><div>");
        if (logo.get(0) != null) out.append("<img alt=\"\" src=\"data:").append(logo.get(1, String.class)).append(";base64,").append(Base64.getEncoder().encodeToString(logo.get(0, byte[].class))).append("\">");
        return out.append("<strong>").append(htmlEscape(c.name())).append("</strong><p class=\"plain\">").append(htmlEscape(c.printDetails())).append("</p></div>")
                .append("<div class=\"title\"><h1>").append(htmlEscape(title)).append("</h1><p>").append(htmlEscape(under)).append("</p></div></header>").toString();
    }

    public String bottom(Company c) {
        return "<footer class=\"plain\">" + htmlEscape(c.printFooter()) + "</footer></body></html>";
    }

    private static final String CSS = """
            @page { size: A4; margin: 16mm 15mm; }
            body { font: 10pt/1.45 'Segoe UI', 'Noto Sans', Arial, sans-serif; color: #1a1f1c; margin: 0; }
            .plain { white-space: pre-line; }
            header { display: flex; justify-content: space-between; gap: 10mm; border-bottom: 1.5pt solid BRAND; padding-bottom: 5mm; margin-bottom: 7mm; }
            header p { margin: 1mm 0 0; } header img { display: block; max-height: 18mm; max-width: 60mm; margin-bottom: 3mm; }
            h1 { font-size: 18pt; line-height: 1.1; margin: 0; color: BRAND; } .title { text-align: right; }
            dl { display: grid; grid-template-columns: 1fr 1fr; gap: 3mm 10mm; margin: 0 0 7mm; } dt { color: #5a655f; font-size: 9pt; } dd { margin: 0; }
            table { width: 100%; border-collapse: collapse; margin-bottom: 7mm; } thead { display: table-header-group; } tr { break-inside: avoid; }
            th { text-align: left; border-bottom: 1pt solid BRAND; } th, td { padding: 2mm; vertical-align: top; } td { border-bottom: .5pt solid #d5dbd7; }
            .right { text-align: right; font-variant-numeric: tabular-nums; } footer { color: #5a655f; }
            .pictures { display: flex; flex-wrap: wrap; gap: 5mm; margin-bottom: 7mm; } .pictures img { max-width: 80mm; max-height: 70mm; break-inside: avoid; }
            .bold header { background: BRAND; color: #fff; padding: 6mm; border: 0; } .bold h1 { color: #fff; }
            tr.head td { font-weight: 600; padding-top: 4mm; border: 0; } tr.total td { font-weight: 600; border-top: .8pt solid #1a1f1c; }
            .compact { font-size: 8.5pt; } .compact th, .compact td { padding: 1mm 1.5mm; } .compact dl { gap: 1.5mm 8mm; }
            """;
}
