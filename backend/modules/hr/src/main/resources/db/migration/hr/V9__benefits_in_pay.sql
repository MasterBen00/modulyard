-- From this day payroll takes the person's part from the wage and books ours. Empty means that it stays outside of pay.
ALTER TABLE hr.benefit ADD COLUMN in_pay_from date;
