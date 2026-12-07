package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.util.List;

public final class AiProposalReviewTest {
    public static void main(String[] args) throws Exception {
        var pg = AiProposalReview.inspect("""
                SELECT 'DELETE FROM invoices';
                SELECT nextval('invoice_number');
                WITH draft AS (SELECT 1 AS id) SELECT draft.missing FROM draft;
                SELECT id FROM invoices FOR SHARE;
                SELECT audit.record_use(id) FROM invoices;
                """, DatabaseType.POSTGRESQL);
        var effects = pg.statements().stream().map(AiProposalReview.Statement::effect).toList();
        if (!effects.equals(List.of(AiProposalReview.Effect.READ, AiProposalReview.Effect.REVIEW,
                AiProposalReview.Effect.READ, AiProposalReview.Effect.REVIEW, AiProposalReview.Effect.REVIEW))
                || pg.statements().get(1).line() != 2
                || pg.findings().stream().noneMatch(issue -> issue.identifier().contains("missing"))) {
            throw new AssertionError("PostgreSQL effects or CTE scope not recognized: " + pg);
        }

        var mysql = AiProposalReview.inspect("""
                USE rehearsal;
                SET @test_variable = 7;
                SELECT @test_variable;
                TRUNCATE TABLE invoices;
                /*!80000 DELETE FROM invoices */;
                SELECT '/*! was text */';
                """, DatabaseType.MYSQL);
        var mysqlEffects = mysql.statements().stream().map(AiProposalReview.Statement::effect).toList();
        if (!mysqlEffects.equals(List.of(AiProposalReview.Effect.SESSION, AiProposalReview.Effect.SESSION,
                AiProposalReview.Effect.READ, AiProposalReview.Effect.REVIEW, AiProposalReview.Effect.REVIEW,
                AiProposalReview.Effect.READ))) {
            throw new AssertionError("MySQL session directives were mixed with writes: " + mysql);
        }
        var mssql = AiProposalReview.inspect("""
                USE [sample];
                SELECT NEXT VALUE FOR [dbo].[invoice_num];
                GO
                SELECT 1;
                """, DatabaseType.SQLSERVER);
        if (!mssql.statements().stream().map(AiProposalReview.Statement::effect).toList()
                .equals(List.of(AiProposalReview.Effect.SESSION, AiProposalReview.Effect.REVIEW, AiProposalReview.Effect.READ))) {
            throw new AssertionError("SQL Server batches or sequence effects were classified incorrectly: " + mssql);
        }

        var oversized = AiProposalReview.inspect("SELECT 1;\n".repeat(151), DatabaseType.H2);
        if (oversized.complete() || oversized.statements().size() != 150) {
            throw new AssertionError("An oversized batch was presented as reviewed");
        }
        System.out.println("AiProposalReviewTest: OK (session effects, sequences, CTEs, locks, calls, executable comments and limits)");
    }
}
