ALTER TABLE user_action_receipts
    DROP CONSTRAINT user_action_receipts_operation_check,
    ADD CONSTRAINT user_action_receipts_operation_check CHECK (operation IN (
        'DIARY_BULK',
        'CONTENT_REVIEW_PUBLICATION',
        'USER_LIST_PUBLICATION',
        'USER_LIST_BULK_PUBLICATION',
        'PICKS_TEMPLATE_PUBLICATION'
    ));
