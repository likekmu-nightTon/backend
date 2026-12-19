#!/bin/bash
# MoneyPlan backend: one-time server setup + (re)deploy on Ubuntu 24.04 (EC2).
# Usage on the server:  bash ~/setup.sh      (expects ~/app.jar uploaded next to it)
# Safe to run again: it only creates the DB user/password the first time,
# and on later runs just replaces the jar and restarts the app.
set -euo pipefail

APP_DIR=/opt/moneyplan

echo "== 1/5 Install Java 21 and MySQL"
sudo apt-get update -y
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y openjdk-21-jre-headless mysql-server curl
sudo timedatectl set-timezone Asia/Seoul
sudo systemctl enable --now mysql

echo "== 2/5 Create app user and folder"
id moneyplan >/dev/null 2>&1 || sudo useradd --system --no-create-home --shell /usr/sbin/nologin moneyplan
sudo mkdir -p "$APP_DIR"

echo "== 3/5 Create the database and its password (first run only)"
if ! sudo test -f "$APP_DIR/app.env"; then
  # The password is made here, on the server, and saved only on the server (root-only file).
  DB_PW=$(openssl rand -hex 16)
  sudo mysql -e "CREATE DATABASE IF NOT EXISTS moneyplan CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
                 CREATE USER IF NOT EXISTS 'moneyplan'@'localhost' IDENTIFIED BY '${DB_PW}';
                 GRANT ALL PRIVILEGES ON moneyplan.* TO 'moneyplan'@'localhost';
                 FLUSH PRIVILEGES;"
  printf 'DB_USERNAME=moneyplan\nDB_PASSWORD=%s\n' "$DB_PW" | sudo tee "$APP_DIR/app.env" >/dev/null
  sudo chmod 600 "$APP_DIR/app.env"
  unset DB_PW
  echo "   DB password saved in $APP_DIR/app.env (not printed)"
else
  echo "   already set up, keeping the existing DB password"
fi

echo "== 4/5 Put the app jar in place"
sudo mv ~/app.jar "$APP_DIR/app.jar"
sudo chown moneyplan:moneyplan "$APP_DIR/app.jar"

echo "== 5/5 Run the app as a service (starts again after reboot or crash)"
sudo tee /etc/systemd/system/moneyplan.service >/dev/null <<'EOF'
[Unit]
Description=MoneyPlan backend
After=network.target mysql.service
Requires=mysql.service

[Service]
User=moneyplan
WorkingDirectory=/opt/moneyplan
EnvironmentFile=/opt/moneyplan/app.env
ExecStart=/usr/bin/java -Xms256m -Xmx768m -Duser.timezone=Asia/Seoul -jar /opt/moneyplan/app.jar
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl daemon-reload
sudo systemctl enable moneyplan
sudo systemctl restart moneyplan

echo "== Waiting for the app to answer on port 8080 ..."
for i in $(seq 1 60); do
  if curl -fs http://localhost:8080/api/v1/months/2026-12/sample >/dev/null; then
    echo "OK: the app is running"
    exit 0
  fi
  sleep 2
done
echo "The app did not answer in 2 minutes. Recent log:"
sudo journalctl -u moneyplan -n 60 --no-pager
exit 1
