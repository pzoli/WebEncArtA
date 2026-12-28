#!/bin/zsh
export FILE_ENC_KEY_BASE64=`openssl rand -base64 32`
export RECAPTCHA_SECRET="GOOGLE_SECRET_FOR_RECAPTCHA"
java -jar WebEncArtA-0.0.1-SNAPSHOT.jar