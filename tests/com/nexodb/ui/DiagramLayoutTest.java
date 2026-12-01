package com.nexodb.ui;

import java.util.ArrayList;
import java.util.List;

public final class DiagramLayoutTest {
    public static void main(String[] args) {
        List<DiagramLayout.Node> nodes = new ArrayList<>();
        for (int i = 0; i < 901; i++) nodes.add(new DiagramLayout.Node("tabla_" + i, 255, 85 + (i % 11) * 25));
        List<DiagramLayout.Placement> placements = DiagramLayout.arrange(nodes);
        if (placements.size() != nodes.size()) throw new AssertionError("Not all diagram cards were placed");
        for (int i = 0; i < placements.size(); i++) for (int j = i + 1; j < placements.size(); j++)
            if (overlaps(placements.get(i), placements.get(j))) throw new AssertionError("Overlapping cards: " + i + "," + j);
        System.out.println("DiagramLayoutTest: OK (901 tarjetas sin superposición)");
    }

    private static boolean overlaps(DiagramLayout.Placement a, DiagramLayout.Placement b) {
        return a.x() < b.x() + b.width() && a.x() + a.width() > b.x()
                && a.y() < b.y() + b.height() && a.y() + a.height() > b.y();
    }
}
