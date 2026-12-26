#!/bin/sh
set -e

# Render.com cáº¥p cá»•ng cÃ´ng khai qua biáº¿n $PORT (máº·c Ä‘á»‹nh 10000)
LISTEN_PORT="${PORT:-10000}"

# Nginx Ä‘á»©ng trÆ°á»›c gá»™p chung 1 cá»•ng duy nháº¥t: /ws -> WebSocket 8887, / -> Web NhÃ¢n viÃªn 8080
cat <<EOF > /etc/nginx/http.d/default.conf
server {
    listen ${LISTEN_PORT};
    location /ws {
        proxy_pass http://127.0.0.1:8887;
        proxy_http_version 1.1;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host \$host;
        proxy_read_timeout 3600s;
    }
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host \$host;
    }
}
EOF

# Khá»Ÿi cháº¡y Java Cloud Server (WebSocket 8887 + Web Portal 8080) rá»“i cháº¡y Nginx á»Ÿ foreground
java -Dfile.encoding=UTF-8 -cp "/app/classes:/app/lib/*" coffeeshift.be.net.CloudServerMain &
sleep 2
exec nginx -g "daemon off;"
