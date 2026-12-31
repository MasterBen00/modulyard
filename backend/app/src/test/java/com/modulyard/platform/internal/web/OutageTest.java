package com.modulyard.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.TransactionSystemException;

/** node cli/bad-day.mjs tries this with a real database that stops and a real disk that is full. */
class OutageTest {

    @Test
    void onlyTroubleThatPassesIsAnOutage() {
        assertThat(Outage.said(new IllegalStateException(new SQLException("terminated", "57P01")))).contains("database");
        assertThat(Outage.said(new SQLTransientConnectionException("No connection is free"))).contains("database");
        assertThat(Outage.said(new TransactionSystemException("JDBC rollback failed"))).contains("database");
        assertThat(Outage.said(new RuntimeException(new SQLException("could not extend file", "53100")))).contains("disk");
        assertThat(Outage.said(new RuntimeException(new SQLException("no such column", "42703")))).isNull();
        assertThat(Outage.said(new NullPointerException())).isNull();
    }

    @Test
    void whatFailsBeforeAMethodIsReachedIsToldTheSameWay() throws Exception {
        var response = new MockHttpServletResponse();
        new Outage().doFilter(new MockHttpServletRequest("GET", "/api/me"), response, (q, a) -> { throw new ServletException(new SQLException("broken", "08006")); });
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("\"detail\":\"The app cannot reach its database");
    }
}
