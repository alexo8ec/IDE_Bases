package com.nexodb.ui;

import java.util.ArrayList;
import java.util.List;

public final class DiagramLayoutTest {
    public static void main(String[] args) {
        for (int size : new int[]{500, 1002, 5000}) verify(size);
        System.out.println("DiagramLayoutTest: OK (500, 1002 and 5000 cards with original sizes and compact bounds)");
    }

    private static void verify(int size) {
        List<DiagramLayout.Node> nodes = new ArrayList<>();
        for (int i = 0; i < size; i++) nodes.add(new DiagramLayout.Node("tabla_" + i, 255 + i % 5 * 32, 85 + i % 11 * 25));
        List<DiagramLayout.Placement> placements = DiagramLayout.arrange(nodes);
        if (placements.size() != nodes.size()) throw new AssertionError("Not all diagram cards were placed");
        int width = 0;
        int height = 0;
        for (int i = 0; i < placements.size(); i++) {
            var node = nodes.get(i);
            var card = placements.get(i);
            if (!node.id().equals(card.id()) || node.width() != card.width() || node.height() != card.height()) {
                throw new AssertionError("The layout changed a card's identity or size: " + card);
            }
            width = Math.max(width, card.x() + card.width());
            height = Math.max(height, card.y() + card.height());
        }
        if (Math.max(width, height) > 2.5 * Math.min(width, height)) {
            throw new AssertionError("The layout produced a strip: " + width + " × " + height);
        }
        for (int i = 0; i < placements.size(); i++) for (int j = i + 1; j < placements.size(); j++)
            if (overlaps(placements.get(i), placements.get(j))) throw new AssertionError("Overlapping cards: " + i + "," + j);
        if (!placements.equals(DiagramLayout.arrange(nodes))) throw new AssertionError("The layout changed on repetition");
    }

    private static boolean overlaps(DiagramLayout.Placement a, DiagramLayout.Placement b) {
        return a.x() < b.x() + b.width() && a.x() + a.width() > b.x()
                && a.y() < b.y() + b.height() && a.y() + a.height() > b.y();
    }
}
