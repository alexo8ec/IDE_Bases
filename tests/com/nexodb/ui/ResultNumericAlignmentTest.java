package com.nexodb.ui;

import java.sql.Types;

/** Keeps numeric result cells aligned consistently with database tools. */
public final class ResultNumericAlignmentTest {
    public static void main(String[] args) {
        int[] numeric = {Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
                Types.DECIMAL, Types.NUMERIC, Types.REAL, Types.FLOAT, Types.DOUBLE};
        for (int type : numeric) if (!QueryResultPanel.isNumericType(type)) {
            throw new AssertionError("El tipo JDBC " + type + " debe alinearse a la derecha.");
        }
        if (QueryResultPanel.isNumericType(Types.VARCHAR) || QueryResultPanel.isNumericType(Types.DATE)) {
            throw new AssertionError("Los tipos textuales y temporales no son numéricos.");
        }
        System.out.println("ResultNumericAlignmentTest: OK (tipos numéricos alineados a la derecha)");
    }
}
