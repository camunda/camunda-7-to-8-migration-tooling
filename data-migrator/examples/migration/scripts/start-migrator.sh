#!/usr/bin/env bash
set -euo pipefail

apt-get update -qq
apt-get install -y -qq unzip libpostgresql-jdbc-java >/dev/null
unzip -q /demo/migrator.zip -d /app
cp /demo/application.yml /app/configuration/application.yml
cp /usr/share/java/postgresql.jar /app/configuration/userlib/postgresql.jar

cd /app
exec ./start.sh "$@"
