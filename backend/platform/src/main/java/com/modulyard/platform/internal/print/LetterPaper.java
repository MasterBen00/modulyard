package com.modulyard.platform.internal.print;

import org.springframework.beans.factory.ObjectProvider;
import com.modulyard.platform.Company;
import com.modulyard.platform.Paper;
import org.springframework.stereotype.Component;

@Component
class LetterPaper implements Paper {

    private final Letterhead letterhead;
    private final Company.Current company;
    private final PdfMaker pdf;
    private final ObjectProvider<PrintController> prints;

    LetterPaper(Letterhead letterhead, Company.Current company, PdfMaker pdf, ObjectProvider<PrintController> prints) {
        this.letterhead = letterhead;
        this.company = company;
        this.pdf = pdf;
        this.prints = prints;
    }

    @Override
    public String page(String title, String under, String body) {
        var c = company.get();
        return letterhead.top(c, title, under) + body + letterhead.bottom(c);
    }

    @Override
    public String record(String type, java.util.UUID id) {
        return prints.getObject().page(type, id).html();
    }

    @Override
    public byte[] pdf(String page) {
        return pdf.make(page);
    }
}
