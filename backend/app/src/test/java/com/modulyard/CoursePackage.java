package com.modulyard;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small course packages, as other tools export them. */
final class CoursePackage {

    static final String PAGE = "<!DOCTYPE html><html><head><title>Lift</title></head><body>Lift with your knees</body></html>";

    private CoursePackage() {}

    static byte[] zip(Map<String, String> files) {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** @param titles one part for each, whose pages are called p0.html, p1.html … */
    static byte[] scorm(String version, String... titles) {
        var items = new StringBuilder();
        var resources = new StringBuilder();
        var files = new LinkedHashMap<String, String>();
        for (int i = 0; i < titles.length; i++) {
            items.append("<item identifier=\"i%d\" identifierref=\"r%d\"><title>%s</title><adlcp:masteryscore>80</adlcp:masteryscore></item>".formatted(i, i, titles[i]));
            resources.append("<resource identifier=\"r%d\" type=\"webcontent\" href=\"p%d.html\"/>".formatted(i, i));
            files.put("course/p" + i + ".html", PAGE);
        }
        files.put("course/style.css", "body { color: green }");
        files.put("../outside.html", "Not here");
        files.put("course/imsmanifest.xml", """
                <?xml version="1.0"?><manifest xmlns="http://www.imsproject.org/xsd/imscp_rootv1p1p2" xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_rootv1p2"><metadata><schemaversion>%s</schemaversion></metadata>
                <organizations default="o"><organization identifier="o"><title>Safe lifting</title>%s</organization></organizations><resources>%s</resources></manifest>""".formatted(version, items, resources));
        return zip(files);
    }

    static byte[] xapi(String activity) {
        return zip(Map.of("tincan.xml", """
                <?xml version="1.0"?><tincan xmlns="http://projecttincan.com/tincan.xsd"><activities><activity id="%s" type="course"><name>Fire drill</name><launch lang="en">start.html</launch></activity></activities></tincan>""".formatted(activity), "start.html", PAGE));
    }

    /** Sends it to the course and makes the lesson of its first part. */
    static Map<String, Object> lesson(LearningDesk d, String course, byte[] zip) {
        var file = d.courseFile(course, "course.zip", zip);
        var made = d.owner.post(LearningDesk.API + "/courses/" + course + "/packages", Map.of("file", file)).ok().body();
        var item = made.get("items").get(0);
        return LearningDesk.lesson("PACKAGE", item.get("title").asString(), "blocks", List.of(Map.of("type", "PACKAGE", "text", item.get("title").asString(), "file", file, "url", item.get("address").asString())));
    }
}
