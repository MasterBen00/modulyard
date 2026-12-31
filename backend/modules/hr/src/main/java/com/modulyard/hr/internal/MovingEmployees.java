package com.modulyard.hr.internal;

import com.modulyard.hr.Hr;
import com.modulyard.platform.MoveIn;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MovingEmployees {

    @Bean
    MoveIn employeesMoveIn() {
        var columns = MoveIn.columns("Employee name", "name", "Full name", "name", "Name", "name", "Employee number", "code", "Employee ID", "code", "Staff number", "code",
                "Date of joining", "joinedOn", "Hire date", "joinedOn", "Joined on", "joinedOn", "Department", "departmentId", "Job title", "positionId", "Designation", "positionId",
                "Position", "positionId", "Branch", "branchId", "Manager", "managerId", "Work email", "workEmail", "Work phone", "workPhone", "Notes", "note");
        var how = "Keep the people who still work here. Use Employee name, Staff number, Joined on, Department, Position, Work email and Work phone.";
        return MoveIn.of(Hr.EMPLOYEE, 50, "Employees", "Add departments and positions first if your file names them.",
                new MoveIn.From("SUITE.employees", "Employees", how, columns),
                new MoveIn.From("SHEET.employees", "Employees", how, columns));
    }
}
