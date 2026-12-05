//! 可选的访问密码（`AIRHAND_WEB_PASSWORD`）。
//!
//! 用浏览器自带的 HTTP Basic 登录框（用户名随意），不需要单独的登录页。登录成功后再发一个 Cookie：
//! 并不是所有浏览器都会在 WebSocket 握手时带上 Basic 凭据，Cookie 则一定会带。
//! Cookie 的值由密码推导而来，所以服务重启后不用重新登录；改密码后旧的 Cookie 立即失效。

use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;

use axum::extract::{ConnectInfo, Request, State};
use axum::http::header::{
    AUTHORIZATION, COOKIE, HOST, LOCATION, SET_COOKIE, WWW_AUTHENTICATE,
};
use axum::http::{HeaderMap, HeaderValue, StatusCode};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use base64::Engine;
use sha2::{Digest, Sha256};

use crate::http::{App, Conn};

const COOKIE_NAME: &str = "airhand_auth";

pub struct Auth {
    password: String,
    token: String,
}

impl Auth {
    pub fn new(password: String) -> Self {
        let token = hex(&Sha256::digest(
            [b"airhand-web-session\0".as_slice(), password.as_bytes()].concat(),
        ));
        Self { password, token }
    }

    /// 请求带着有效的 Cookie
    fn cookie_ok(&self, headers: &HeaderMap) -> bool {
        headers
            .get_all(COOKIE)
            .iter()
            .filter_map(|v| v.to_str().ok())
            .flat_map(|v| v.split(';'))
            .filter_map(|kv| kv.trim().strip_prefix(COOKIE_NAME)?.strip_prefix('='))
            .any(|v| same(v, &self.token))
    }

    /// `None`：没有提供密码；`Some(ok)`：提供了，是否正确
    fn basic(&self, headers: &HeaderMap) -> Option<bool> {
        let value = headers.get(AUTHORIZATION)?.to_str().ok()?;
        let (scheme, encoded) = value.trim().split_once(' ')?;
        if !scheme.eq_ignore_ascii_case("basic") {
            return None;
        }
        let decoded = base64::engine::general_purpose::STANDARD
            .decode(encoded.trim())
            .ok()?;
        let decoded = String::from_utf8_lossy(&decoded);
        // 用户名随意，只看密码
        let password = decoded.split_once(':').map_or("", |(_, p)| p);
        Some(same(password, &self.password))
    }

    fn set_cookie(&self, secure: bool) -> HeaderValue {
        let secure = if secure { "; Secure" } else { "" };
        HeaderValue::from_str(&format!(
            "{COOKIE_NAME}={}; Path=/; HttpOnly; SameSite=Strict{secure}",
            self.token
        ))
        .expect("valid cookie")
    }
}

/// 中间件：没有设置密码时直接放行；配置了密码时拒绝非回环的明文 HTTP 认证请求
pub async fn check(State(app): State<Arc<App>>, req: Request, next: Next) -> Response {
    let Some(auth) = &app.auth else {
        return next.run(req).await;
    };
    let conn_tls = req.extensions().get::<Conn>().is_some_and(|c| c.tls);
    let is_tls = conn_tls || app.behind_proxy;
    let is_loopback = req
        .extensions()
        .get::<ConnectInfo<SocketAddr>>()
        .is_some_and(|ConnectInfo(addr)| addr.ip().is_loopback());

    if !is_tls && !is_loopback {
        return https_required(&req);
    }

    if auth.cookie_ok(req.headers()) {
        return next.run(req).await;
    }
    match auth.basic(req.headers()) {
        Some(true) => {
            let mut res = next.run(req).await;
            res.headers_mut()
                .append(SET_COOKIE, auth.set_cookie(is_tls));
            res
        }
        Some(false) => {
            // 密码错误：放慢一点，让暴力猜测更难
            tokio::time::sleep(Duration::from_millis(500)).await;
            unauthorized()
        }
        None => unauthorized(),
    }
}

fn https_required(req: &Request) -> Response {
    if let Some(host) = req
        .headers()
        .get(HOST)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|h| {
            !h.is_empty()
                && !h
                    .chars()
                    .any(|c| c.is_control() || c.is_whitespace() || c == '/' || c == '\\' || c == '@')
        })
    {
        let path_and_query = req
            .uri()
            .path_and_query()
            .map_or("/", |pq| pq.as_str());
        let location = format!("https://{host}{path_and_query}");
        if location.parse::<axum::http::Uri>().is_ok()
            && let Ok(val) = HeaderValue::from_str(&location)
        {
            return (StatusCode::PERMANENT_REDIRECT, [(LOCATION, val)]).into_response();
        }
    }
    (StatusCode::UPGRADE_REQUIRED, "Airhand: HTTPS is required").into_response()
}

fn unauthorized() -> Response {
    (
        StatusCode::UNAUTHORIZED,
        [(
            WWW_AUTHENTICATE,
            HeaderValue::from_static(r#"Basic realm="Airhand", charset="UTF-8""#),
        )],
        "Airhand: password required",
    )
        .into_response()
}

/// 比较时间与内容无关（先各自取哈希，再逐字节比较）
fn same(a: &str, b: &str) -> bool {
    let (a, b) = (Sha256::digest(a.as_bytes()), Sha256::digest(b.as_bytes()));
    a.iter()
        .zip(b.iter())
        .fold(0u8, |acc, (x, y)| acc | (x ^ y))
        == 0
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn headers(pairs: &[(axum::http::HeaderName, &str)]) -> HeaderMap {
        let mut h = HeaderMap::new();
        for (k, v) in pairs {
            h.append(k.clone(), HeaderValue::from_str(v).unwrap());
        }
        h
    }

    #[test]
    fn basic_and_cookie() {
        let auth = Auth::new("s3cret:x".into());
        let basic = |user_pass: &str| {
            let enc = base64::engine::general_purpose::STANDARD.encode(user_pass);
            auth.basic(&headers(&[(AUTHORIZATION, &format!("Basic {enc}"))]))
        };
        assert_eq!(basic("anyone:s3cret:x"), Some(true));
        assert_eq!(basic(":s3cret:x"), Some(true));
        assert_eq!(basic("anyone:wrong"), Some(false));
        assert_eq!(basic("no-colon"), Some(false));
        assert_eq!(auth.basic(&headers(&[(AUTHORIZATION, "Bearer x")])), None);
        assert_eq!(auth.basic(&HeaderMap::new()), None);

        let cookie = auth.set_cookie(true);
        let cookie = cookie.to_str().unwrap();
        assert!(cookie.ends_with("; Secure"), "{cookie}");
        let pair = cookie.split(';').next().unwrap();
        assert!(auth.cookie_ok(&headers(&[(COOKIE, &format!("a=b; {pair}; c=d"))])));
        assert!(!auth.cookie_ok(&headers(&[(COOKIE, "airhand_auth=nope")])));
        assert!(!auth.cookie_ok(&HeaderMap::new()));
        // 换了密码，旧 Cookie 失效
        assert!(!Auth::new("other".into()).cookie_ok(&headers(&[(COOKIE, pair)])));
    }

    fn test_app(behind_proxy: bool) -> Arc<App> {
        let link = airhand_link::LinkConfig::new(
            "127.0.0.1:4433",
            "",
            "Airhand Test".to_string(),
            "test".to_string(),
        )
        .unwrap();
        Arc::new(App {
            link: Arc::new(link),
            auth: Some(Auth::new("s3cret".into())),
            behind_proxy,
            identity: airhand_link::secure::Identity::generate(),
        })
    }

    fn test_router(app: Arc<App>, hit: Arc<std::sync::atomic::AtomicBool>) -> axum::Router {
        axum::Router::new()
            .route(
                "/ws",
                axum::routing::get(move || {
                    let hit = hit.clone();
                    async move {
                        hit.store(true, std::sync::atomic::Ordering::SeqCst);
                        "ok"
                    }
                }),
            )
            .layer(axum::middleware::from_fn_with_state(app, check))
    }

    fn basic_header(user_pass: &str) -> String {
        let enc = base64::engine::general_purpose::STANDARD.encode(user_pass);
        format!("Basic {enc}")
    }

    #[tokio::test]
    async fn non_loopback_plaintext_redirects_without_auth_or_cookie() {
        use std::sync::atomic::{AtomicBool, Ordering};
        use tower::ServiceExt;

        let hit = Arc::new(AtomicBool::new(false));
        let router = test_router(test_app(false), hit.clone());
        let mut req = Request::builder()
            .uri("/ws?token=1")
            .header(HOST, "console.example.com:8080")
            .header(AUTHORIZATION, basic_header("user:s3cret"))
            .body(axum::body::Body::empty())
            .unwrap();
        req.extensions_mut()
            .insert(ConnectInfo("203.0.113.10:12345".parse::<SocketAddr>().unwrap()));
        req.extensions_mut().insert(Conn { tls: false });

        let res = router.clone().oneshot(req).await.unwrap();
        assert_eq!(res.status(), StatusCode::PERMANENT_REDIRECT);
        assert_eq!(
            res.headers().get(LOCATION).unwrap(),
            "https://console.example.com:8080/ws?token=1"
        );
        assert!(res.headers().get(SET_COOKIE).is_none());
        assert!(res.headers().get(WWW_AUTHENTICATE).is_none());
        assert!(!hit.load(Ordering::SeqCst));

        // 缺少 Host 头时返回 426 Upgrade Required，同样不认证、不下发 Cookie
        let mut req_no_host = Request::builder()
            .uri("/ws")
            .header(AUTHORIZATION, basic_header("user:s3cret"))
            .body(axum::body::Body::empty())
            .unwrap();
        req_no_host
            .extensions_mut()
            .insert(ConnectInfo("203.0.113.10:12345".parse::<SocketAddr>().unwrap()));
        req_no_host.extensions_mut().insert(Conn { tls: false });

        let res_no_host = router.oneshot(req_no_host).await.unwrap();
        assert_eq!(res_no_host.status(), StatusCode::UPGRADE_REQUIRED);
        assert!(res_no_host.headers().get(SET_COOKIE).is_none());
        assert!(!hit.load(Ordering::SeqCst));
    }

    #[tokio::test]
    async fn tls_and_behind_proxy_issue_secure_cookie() {
        use std::sync::atomic::{AtomicBool, Ordering};
        use tower::ServiceExt;

        for (tls, behind_proxy) in [(true, false), (false, true)] {
            let hit = Arc::new(AtomicBool::new(false));
            let router = test_router(test_app(behind_proxy), hit.clone());
            let mut req = Request::builder()
                .uri("/ws")
                .header(AUTHORIZATION, basic_header("user:s3cret"))
                .body(axum::body::Body::empty())
                .unwrap();
            req.extensions_mut()
                .insert(ConnectInfo("203.0.113.10:12345".parse::<SocketAddr>().unwrap()));
            req.extensions_mut().insert(Conn { tls });

            let res = router.oneshot(req).await.unwrap();
            assert_eq!(res.status(), StatusCode::OK);
            assert!(hit.load(Ordering::SeqCst));
            let set_cookie = res.headers().get(SET_COOKIE).unwrap().to_str().unwrap();
            assert!(set_cookie.contains("; Secure"), "{set_cookie}");
        }
    }

    #[tokio::test]
    async fn loopback_http_allows_debugging_without_secure_cookie() {
        use std::sync::atomic::{AtomicBool, Ordering};
        use tower::ServiceExt;

        let hit = Arc::new(AtomicBool::new(false));
        let router = test_router(test_app(false), hit.clone());
        let mut req = Request::builder()
            .uri("/ws")
            .header(AUTHORIZATION, basic_header("user:s3cret"))
            .body(axum::body::Body::empty())
            .unwrap();
        req.extensions_mut()
            .insert(ConnectInfo("127.0.0.1:54321".parse::<SocketAddr>().unwrap()));
        req.extensions_mut().insert(Conn { tls: false });

        let res = router.clone().oneshot(req).await.unwrap();
        assert_eq!(res.status(), StatusCode::OK);
        assert!(hit.load(Ordering::SeqCst));
        let set_cookie = res.headers().get(SET_COOKIE).unwrap().to_str().unwrap();
        assert!(!set_cookie.contains("; Secure"), "{set_cookie}");

        // 回环带上该 Cookie 后可直接访问
        let cookie_pair = set_cookie.split(';').next().unwrap();
        let mut req2 = Request::builder()
            .uri("/ws")
            .header(COOKIE, cookie_pair)
            .body(axum::body::Body::empty())
            .unwrap();
        req2.extensions_mut()
            .insert(ConnectInfo("127.0.0.1:54321".parse::<SocketAddr>().unwrap()));
        req2.extensions_mut().insert(Conn { tls: false });

        let res2 = router.oneshot(req2).await.unwrap();
        assert_eq!(res2.status(), StatusCode::OK);
    }
}
