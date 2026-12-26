package com.modulyard.platform;

/** Whether the plan of this company has room for more. Inside a transaction. Without a plan there always is. */
public interface PlanRoom {

    void onePersonMore();

    void oneFileMore(long bytes);
}
