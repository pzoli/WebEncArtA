# WebEncArtA

This is a SpringBoot server for on-the-fly AES256 encryption.

## Setup

Please set following environment variables
```
# 32 byte length encryption key extension for add extension to user short passwords
export FILE_ENC_KEY_BASE64

# Google reCAPTCHA secret key for check upload user is a human
export RECAPTCHA_SECRET
```

Upload metadata is stored in a persistent SQLite database at `./webencarta.db`.
The database schema is created and updated automatically by JPA.

If an upload uses a `userpassword`, provide the same value when downloading:
send it in the `X-User-Password` request header, or as the `userpassword` query
parameter when downloading directly in a browser.