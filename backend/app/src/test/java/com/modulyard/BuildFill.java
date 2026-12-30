package com.modulyard;

import static com.modulyard.BuildDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class BuildFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var b = new BuildDesk(owner);
        var project = b.won("MEASURED");
        var machine = add(owner, MACHINE, with("name", "Mixer", "hourCost", 6, "projectId", project));
        b.sheet(project, 1, "machines", List.of(with("machineId", machine, "hours", 4)));
        var drawing = owner.upload("/api/construction/projects/" + project + "/drawings?code=A1&name=Floor&revision=A", "a.png", BuildDesk.PNG).ok().body().get("id").asString();
        var question = add(owner, QUESTION, with("projectId", project, "name", "Colour", "text", "Which one?", "contactId", b.other, "drawingId", drawing));
        b.act(QUESTION, question, "send").ok();
        add(owner, VARIATION, with("projectId", project, "name", "More wall", "reason", "CLIENT", "lines", List.of(with("name", "Wall", "unit", "m²", "quantity", 2, "price", 50))));
        add(owner, DEFECT, with("projectId", project, "name", "Crack", "contactId", b.other));
        var list = add(owner, CHECKLIST, with("name", "Walls", "kind", "QUALITY", "lines", List.of(with("text", "Level", "must", true))));
        add(owner, INSPECTION, with("projectId", project, "checklistId", list));
        add(owner, INCIDENT, with("projectId", project, "name", "Board fell", "kind", "NEAR_MISS"));
    }
}
