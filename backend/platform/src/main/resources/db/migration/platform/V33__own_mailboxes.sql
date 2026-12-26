-- A mailbox can also be one person's own. Then its sent mail is read too, and the list of mail keeps neither sender nor subject.
ALTER TABLE platform.mailbox DROP CONSTRAINT mailbox_company_id_receiver_key;
ALTER TABLE platform.mailbox ADD COLUMN user_id uuid REFERENCES platform.app_user;
ALTER TABLE platform.mailbox ADD COLUMN sent_folder text;
ALTER TABLE platform.mailbox ADD COLUMN sent_validity bigint;
ALTER TABLE platform.mailbox ADD COLUMN sent_uid bigint;
CREATE UNIQUE INDEX mailbox_of_all ON platform.mailbox (company_id, receiver) WHERE user_id IS NULL;
CREATE UNIQUE INDEX mailbox_of_one ON platform.mailbox (company_id, receiver, user_id) WHERE user_id IS NOT NULL;
ALTER TABLE platform.mailbox_mail ADD COLUMN sent boolean NOT NULL DEFAULT false;
ALTER TABLE platform.mailbox_mail DROP CONSTRAINT mailbox_mail_company_id_mailbox_id_uid_key;
ALTER TABLE platform.mailbox_mail ADD CONSTRAINT mailbox_mail_once UNIQUE (company_id, mailbox_id, sent, uid);
