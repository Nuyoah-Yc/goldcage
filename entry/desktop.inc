root /usr/share/nginx/html;

location ~ "^/(?<key>[0-9a-f]{12})/" {
    # 地址里有变量时，nginx 原样转发请求路径；桌面按同样的前缀提供网页
    proxy_pass http://goldcage-$key-$scope:3000;
    proxy_http_version 1.1;
    # 保留浏览器的 Host（含端口），桌面据此核对 WebSocket 是否来自同一个地址
    proxy_set_header Host $http_host;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection $connection_upgrade;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto $scheme;
    # 换成每台桌面各自的 realm，见 nginx.conf
    proxy_hide_header WWW-Authenticate;
    add_header WWW-Authenticate $desktop_challenge always;
    # 画面和文件传输都是边收边发，不限制上传大小
    proxy_buffering off;
    proxy_request_buffering off;
    client_max_body_size 0;
    proxy_connect_timeout 3s;
    proxy_read_timeout 1h;
    proxy_send_timeout 1h;
    error_page 502 504 /unavailable.html;
}

location ~ "^/[0-9a-f]{12}$" {
    return 301 $uri/;
}

location = /unavailable.html {
    internal;
    add_header Cache-Control no-store;
}

location / {
    return 404;
    error_page 404 /unavailable.html;
}
