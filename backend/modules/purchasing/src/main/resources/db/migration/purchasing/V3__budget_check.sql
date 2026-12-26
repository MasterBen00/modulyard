-- Orders that go over a budget need someone who may do that.
ALTER TABLE purchasing.settings ADD budget_check boolean NOT NULL DEFAULT false;
