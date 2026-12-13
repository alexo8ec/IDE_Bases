package com.nexodb.db;

import com.nexodb.db.SqlCompletionScope.Source;
import java.sql.SQLException;
import java.util.List;

interface SqlColumnCatalog {
    enum Access { SELECT, INSERT, UPDATE, CTE_UPDATE }

    record Columns(List<SqlColumnCompletion.CatalogColumn> visible, boolean complete) {
        static final Columns UNKNOWN = new Columns(List.of(), false);
    }

    Columns columns(Source source, Access access, String database) throws SQLException;
}
