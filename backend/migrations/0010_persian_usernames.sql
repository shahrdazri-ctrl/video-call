-- Keep existing normalized Latin handles and allow Persian handles without mixed alphabets.
ALTER TABLE usernames DROP CONSTRAINT usernames_username_check,
    ADD CONSTRAINT usernames_username_check CHECK (
        username ~ '^[a-z][a-z0-9_]{2,31}$'
        OR username ~ '^[آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤأ][آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤأ0-9_]{2,31}$'
    );
