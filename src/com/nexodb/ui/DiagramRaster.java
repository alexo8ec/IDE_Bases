package com.nexodb.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** A diagram snapshot whose image can be created without accessing live Swing components. */
record DiagramRaster(Region area, boolean grid, Palette palette, Font font,
                     List<Card> cards, List<Link> links) {
    private static final int MAX_EDGE = 12_000;
    private static final int MAX_PIXELS = 12_000_000;

    record Region(int x, int y, int width, int height) {}
    record Palette(Color background, Color minorGrid, Color majorGrid, Color text, Color detail, Color connector) {}
    record Card(int x, int y, int width, int height, String title, String kind, Color surface, Color header,
                Color outline, Color rowAlternate, int rowHeight, int scroll, List<Row> rows) {
        Card { rows = List.copyOf(rows); }
    }
    record Row(String name, String detail) {}
    record Anchor(int x, int y) {}
    record Link(Anchor from, Anchor to, int bend, boolean firstColumn) {}

    DiagramRaster {
        cards = List.copyOf(cards);
        links = List.copyOf(links);
    }

    BufferedImage render(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new CancellationException();
        double scale = Math.min(1, Math.min(MAX_EDGE / (double) Math.max(area.width(), area.height()),
                Math.sqrt(MAX_PIXELS / ((double) area.width() * area.height()))));
        int rasterWidth = Math.max(1, (int) (area.width() * scale));
        int rasterHeight = Math.max(1, (int) (area.height() * scale));
        var image = new BufferedImage(rasterWidth, rasterHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(palette.background());
            graphics.fillRect(0, 0, rasterWidth, rasterHeight);
            graphics.scale(scale, scale);
            graphics.translate(-area.x(), -area.y());
            graphics.clipRect(area.x(), area.y(), area.width(), area.height());
            if (grid) drawGrid(graphics, scale);
            graphics.setColor(palette.connector());
            graphics.setFont(font.deriveFont(10f));
            for (Link link : links) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                drawLink(graphics, link);
            }
            for (Card card : cards) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                drawCard(graphics, card);
            }
        } finally { graphics.dispose(); }
        return image;
    }

    private void drawGrid(Graphics2D graphics, double scale) {
        int step = scale < .04 ? 500 : scale < .2 ? 50 : 10;
        for (int x = area.x() / step * step; x < area.x() + area.width(); x += step) {
            graphics.setColor(x % 50 == 0 ? palette.majorGrid() : palette.minorGrid());
            graphics.drawLine(x, area.y(), x, area.y() + area.height());
        }
        for (int y = area.y() / step * step; y < area.y() + area.height(); y += step) {
            graphics.setColor(y % 50 == 0 ? palette.majorGrid() : palette.minorGrid());
            graphics.drawLine(area.x(), y, area.x() + area.width(), y);
        }
    }

    private static void drawLink(Graphics2D graphics, Link link) {
        Anchor from = link.from(), to = link.to();
        graphics.drawLine(from.x(), from.y(), link.bend(), from.y());
        graphics.drawLine(link.bend(), from.y(), link.bend(), to.y());
        graphics.drawLine(link.bend(), to.y(), to.x(), to.y());
        int arrow = link.bend() <= to.x() ? -7 : 7;
        graphics.drawLine(to.x(), to.y(), to.x() + arrow, to.y() - 5);
        graphics.drawLine(to.x(), to.y(), to.x() + arrow, to.y() + 5);
        if (link.firstColumn()) graphics.drawString("FK", link.bend() - 7, Math.min(from.y(), to.y()) - 9);
    }

    private void drawCard(Graphics2D canvas, Card card) {
        Graphics2D graphics = (Graphics2D) canvas.create(card.x(), card.y(), card.width(), card.height());
        try {
            graphics.setColor(card.surface());
            graphics.fillRect(0, 0, card.width(), card.height());
            int titleHeight = headerHeight(card.height(), font);
            graphics.setColor(card.header());
            graphics.fillRect(0, 0, card.width(), titleHeight);
            graphics.setColor(card.outline());
            graphics.drawRect(0, 0, card.width() - 1, card.height() - 1);
            graphics.drawLine(1, titleHeight, card.width() - 2, titleHeight);
            graphics.setFont(font.deriveFont(Font.PLAIN, 10f));
            int kindWidth = graphics.getFontMetrics().stringWidth(card.kind());
            int baseline = (titleHeight + graphics.getFontMetrics().getAscent() - graphics.getFontMetrics().getDescent()) / 2;
            graphics.setColor(palette.detail());
            graphics.drawString(card.kind(), 10, baseline);
            graphics.setFont(font.deriveFont(Font.BOLD));
            graphics.setColor(palette.text());
            graphics.drawString(ellipsize(graphics, card.title(), card.width() - kindWidth - 26), kindWidth + 16, baseline);
            graphics.clipRect(1, titleHeight + 1, card.width() - 2, card.height() - titleHeight - 2);
            graphics.setFont(font);
            int inset = 7;
            int firstRow = Math.min(card.rows().size(), card.scroll() / card.rowHeight());
            int y = titleHeight + 1 - card.scroll() % card.rowHeight();
            for (int row = firstRow; row < card.rows().size() && y < card.height(); row++, y += card.rowHeight()) {
                Row field = card.rows().get(row);
                if (row % 2 == 1) {
                    graphics.setColor(card.rowAlternate());
                    graphics.fillRect(1, y, card.width() - 2, card.rowHeight());
                }
                graphics.setColor(palette.text());
                int textY = y + (card.rowHeight() + graphics.getFontMetrics().getAscent() - graphics.getFontMetrics().getDescent()) / 2;
                String name = ellipsize(graphics, field.name(), card.width() - inset * 2);
                graphics.drawString(name, inset, textY);
                int detailX = inset * 2 + graphics.getFontMetrics().stringWidth(name);
                graphics.setColor(palette.detail());
                graphics.drawString(ellipsize(graphics, field.detail(), card.width() - detailX - inset), detailX, textY);
            }
        } finally { graphics.dispose(); }
    }

    static int headerHeight(int cardHeight, Font font) {
        return Math.min(cardHeight, Math.max(32, font.getSize() + 15));
    }

    private static String ellipsize(Graphics2D graphics, String text, int pixels) {
        var metrics = graphics.getFontMetrics();
        if (metrics.stringWidth(text) <= pixels) return text;
        String ellipsis = "…";
        if (metrics.stringWidth(ellipsis) > pixels) return "";
        int end = text.length();
        while (end > 0) {
            end = text.offsetByCodePoints(end, -1);
            String clipped = text.substring(0, end) + ellipsis;
            if (metrics.stringWidth(clipped) <= pixels) return clipped;
        }
        return ellipsis;
    }
}
