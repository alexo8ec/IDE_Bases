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
        int gapX = 28, gapY = 34, left = 36, top = 32;
        double paddedArea = 0;
        int widest = 0;
        for (Node node : nodes) {
            paddedArea += (node.width() + (double) gapX) * (node.height() + (double) gapY);
            widest = Math.max(widest, node.width());
        }
        int usableWidth = Math.max(widest, Math.max(1200, (int) Math.ceil(Math.sqrt(paddedArea * 1.55))));
        List<Placement> result = new ArrayList<>(nodes.size());
        int x = left, y = top, rowHeight = 0;
        for (Node node : nodes) {
            if (x != left && x - left + node.width() > usableWidth) {
                x = left;
                y += rowHeight + gapY;
                rowHeight = 0;
            }
            result.add(new Placement(node.id(), x, y, node.width(), node.height()));
            x += node.width() + gapX;
            rowHeight = Math.max(rowHeight, node.height());
        }
        return List.copyOf(result);
    }
}
