package com.nexodb.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Deterministic, non-overlapping placement for ER diagram cards. */
public final class DiagramLayout {
    public record Node(String id, int width, int height) {
        public Node {
            id = Objects.toString(id, "");
            width = Math.max(190, width);
            height = Math.max(85, height);
        }
    }

    public record Placement(String id, int x, int y, int width, int height) {}

    private DiagramLayout() {}

    public static List<Placement> arrange(List<Node> nodes) {
        if (nodes == null || nodes.isEmpty()) return List.of();
        int columns = nodes.size() > 600 ? 8 : nodes.size() > 240 ? 7 : nodes.size() > 80 ? 6 : nodes.size() > 24 ? 5 : 4;
        int gapX = 28, gapY = 34, left = 36, top = 32, cellWidth = 285;
        int rows = (nodes.size() + columns - 1) / columns;
        int[] rowHeights = new int[rows];
        for (int index = 0; index < nodes.size(); index++) {
            Node node = nodes.get(index);
            int row = index / columns;
            rowHeights[row] = Math.max(rowHeights[row], node.height());
        }
        List<Placement> result = new ArrayList<>(nodes.size());
        int y = top;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int index = row * columns + column;
                if (index >= nodes.size()) break;
                Node node = nodes.get(index);
                result.add(new Placement(node.id(), left + column * (cellWidth + gapX), y,
                        Math.min(node.width(), cellWidth), node.height()));
            }
            y += rowHeights[row] + gapY;
        }
        return List.copyOf(result);
    }
}
