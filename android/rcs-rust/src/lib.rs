use std::collections::VecDeque;
#[cfg(feature = "rcs")]
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use serde::Serialize;

const MAX_MESSAGES: usize = 500;

#[derive(Clone, Debug, Serialize)]
pub struct RcsMessage {
    pub id: String,
    pub contact: String,
    pub text: String,
    pub mine: bool,
    pub time: u64,
    pub status: String,
    // Used only inside the encrypted history to recognize retransmissions after restart.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub receipt: Option<(i32, String)>,
}

#[derive(Clone, Debug, Serialize)]
pub struct RcsStatus {
    pub available: bool,
    pub state: String,
    pub config_status: String,
    pub ims_config: String,
    pub rcs_config: String,
    pub last_error: String,
}

#[allow(dead_code)]
#[derive(Default)]
struct SharedState {
    registration: String,
    config_status: String,
    ims_config: String,
    rcs_config: String,
    last_error: String,
    messages: VecDeque<RcsMessage>,
    generation: u64,
    received: VecDeque<(i32, String, String)>,
}

#[allow(dead_code)]
impl SharedState {
    fn accept_incoming(&mut self, sub: i32, sender: &str, imdn: &str) -> bool {
        if imdn.is_empty() || imdn.len() > 256 {
            return true;
        }
        let key = (sub, sender.to_string(), imdn.to_string());
        if self.received.contains(&key) {
            return false;
        }
        if self.received.len() >= MAX_MESSAGES {
            self.received.pop_front();
        }
        self.received.push_back(key);
        true
    }

    fn push_message(
        &mut self,
        contact: String,
        text: String,
        mine: bool,
        status: String,
    ) -> RcsMessage {
        let msg = RcsMessage {
            id: format!("rcs-{}", uuid::Uuid::new_v4()),
            receipt: None,
            contact,
            text,
            mine,
            time: now_millis(),
            status,
        };
        if self.messages.len() >= MAX_MESSAGES {
            self.messages.pop_front();
        }
        self.messages.push_back(msg.clone());
        msg
    }

    fn receive(&mut self, sub: i32, sender: String, imdn: &str, body: &str) -> bool {
        if !self.accept_incoming(sub, &sender, imdn) {
            return false;
        }
        self.push_message(sender, body.to_string(), false, "received".to_string());
        if !imdn.is_empty() && imdn.len() <= 256 {
            self.messages.back_mut().unwrap().receipt = Some((sub, imdn.to_string()));
        }
        true
    }

    fn complete(&mut self, id: &str, code: u16) -> bool {
        let Some(item) = self.messages.iter_mut().find(|m| m.id == id && m.mine) else {
            return false;
        };
        if item.status != "sending" && item.status != "Delivery unknown" {
            return false;
        }
        item.status = match code {
            // A transport acknowledgement does not confirm the recipient read the message.
            200..=299 => "sent".to_string(),
            0 | 408 | 504 => "Delivery unknown".to_string(),
            100..=199 => return false,
            _ => format!("Failed ({code})"),
        };
        true
    }

    fn status(&self) -> RcsStatus {
        RcsStatus {
            available: cfg!(feature = "rcs"),
            state: if self.registration.is_empty() {
                "idle".to_string()
            } else {
                self.registration.clone()
            },
            config_status: self.config_status.clone(),
            ims_config: self.ims_config.clone(),
            rcs_config: self.rcs_config.clone(),
            last_error: self.last_error.clone(),
        }
    }
}

#[allow(dead_code)]
fn now_millis() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[cfg(feature = "rcs")]
mod backend {
    use super::*;
    use rust_rcs_client::context::Context;
    use rust_rcs_client::messaging::ffi::RecipientType;
    use rust_rcs_client::provisioning::device_configuration::start_auto_config;
    use rust_rcs_client::rcs_engine::{RcsEngine, RcsEngineRegistrationState};
    use tokio::runtime::Runtime;

    pub struct EngineHolder {
        pub rt: Arc<Runtime>,
        pub context: Option<Arc<Context>>,
        pub engine: Option<RcsEngine>,
        pub shared: Arc<Mutex<SharedState>>,
    }

    // Keep the Kotlin singleton, never an Activity. Signal after releasing the message lock.
    static EVENTS: OnceLock<(jni::JavaVM, jni::objects::GlobalRef)> = OnceLock::new();

    pub fn events(env: &JNIEnv, receiver: &jni::objects::JObject) {
        if EVENTS.get().is_none() {
            if let (Ok(vm), Ok(target)) = (env.get_java_vm(), env.new_global_ref(receiver)) {
                let _ = EVENTS.set((vm, target));
            }
        }
    }

    fn changed(incoming: bool) {
        let Some((vm, target)) = EVENTS.get() else { return };
        let Ok(mut env) = vm.attach_current_thread() else { return };
        let args = [jni::objects::JValue::Bool(u8::from(incoming))];
        if env.call_method(target.as_obj(), "messagesChanged", "(Z)V", &args).is_err() {
            let _ = env.exception_clear();
        }
    }

    static HOLDER: OnceLock<Mutex<EngineHolder>> = OnceLock::new();

    fn holder() -> Result<&'static Mutex<EngineHolder>, String> {
        if let Some(h) = HOLDER.get() {
            return Ok(h);
        }
        let rt = Runtime::new().map_err(|e| format!("tokio runtime failed: {e}"))?;
        let _ = HOLDER.set(Mutex::new(EngineHolder {
            rt: Arc::new(rt),
            context: None,
            engine: None,
            shared: Arc::new(Mutex::new(SharedState::default())),
        }));
        Ok(HOLDER.get().unwrap())
    }

    fn ensure_context(h: &mut EngineHolder, fs_root_dir: &str) -> Arc<Context> {
        if let Some(ctx) = &h.context {
            return Arc::clone(ctx);
        }
        let ctx = Arc::new(Context::new(fs_root_dir, Arc::clone(&h.rt)));
        h.context = Some(Arc::clone(&ctx));
        ctx
    }

    pub fn init(fs_root_dir: &str) -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Failed to initialize Rust RCS runtime");
        };
        let mut h = lock.lock().unwrap();
        ensure_context(&mut h, fs_root_dir);
        let mut st = h.shared.lock().unwrap();
        if st.registration.is_empty() {
            st.registration = "idle".to_string();
        }
        st.status()
    }

    pub fn start_config(
        sub_id: i32,
        mcc: u16,
        mnc: u16,
        imsi: &str,
        imei: &str,
        msisdn: &str,
        fs_root_dir: &str,
    ) -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Runtime not available");
        };
        let mut h = lock.lock().unwrap();
        if !(6..=15).contains(&imsi.len()) || !imsi.bytes().all(|b| b.is_ascii_digit()) {
            return error_status("Invalid subscriber identifier");
        }
        let cache = std::path::Path::new(fs_root_dir).join(imsi);
        let ctx = ensure_context(&mut h, fs_root_dir);
        let rt = Arc::clone(&h.rt);
        let shared = Arc::clone(&h.shared);
        {
            let mut st = shared.lock().unwrap();
            if !matches!(st.config_status.as_str(), "" | "error") {
                return st.status();
            }
            st.config_status = "configuring".to_string();
            st.last_error.clear();
        }
        let imsi = imsi.to_string();
        let imei = imei.to_string();
        let msisdn_opt = if msisdn.trim().is_empty() {
            None
        } else {
            Some(msisdn.trim().to_string())
        };
        let shared_prog = Arc::clone(&shared);
        rt.spawn(async move {
            let request = start_auto_config(
                sub_id,
                mcc,
                mnc,
                &imei,
                &imsi,
                msisdn_opt.as_deref(),
                ctx,
                move |code| {
                    let mut st = shared_prog.lock().unwrap();
                    st.config_status = if code == 1 {
                        "otp_required".to_string()
                    } else {
                        format!("progress:{code}")
                    };
                    drop(st);
                    changed(false);
                },
            );
            let res = tokio::time::timeout(std::time::Duration::from_secs(120), request).await;
            // The upstream client uses a temporary, subscriber-specific XML file.
            let _ = std::fs::remove_file(cache);

            let mut st = shared.lock().unwrap();
            match res {
                Ok(Ok((_msisdn, rcs_app, ims_app))) => {
                    match (ims_app.to_c_string(), rcs_app.to_c_string()) {
                        (Ok(ims), Ok(rcs)) => {
                            st.ims_config = ims.to_string_lossy().into_owned();
                            st.rcs_config = rcs.to_string_lossy().into_owned();
                            st.config_status = "configured".to_string();
                            st.last_error.clear();
                        }
                        _ => {
                            st.config_status = "error".to_string();
                            st.last_error = "Failed to serialize carrier XML".to_string();
                        }
                    }
                }
                Ok(Err(status)) => {
                    st.last_error = if st.config_status == "otp_required" {
                        "CodeExpired".to_string()
                    } else {
                        format!("Auto-config failed: {status:?}")
                    };
                    st.config_status = "error".to_string();
                }
                Err(_) => {
                    st.config_status = "error".to_string();
                    st.last_error = "SetupTimeout".to_string();
                }
            }
            drop(st);
            changed(false);
        });
        let st = h.shared.lock().unwrap();
        st.status()
    }

    pub fn input_otp(otp: &str) -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Runtime not available");
        };
        let h = lock.lock().unwrap();
        let mut st = h.shared.lock().unwrap();
        if st.config_status == "otp_required"
            && (1..=16).contains(&otp.len())
            && otp.bytes().all(|b| b.is_ascii_digit())
        {
            if let Some(ctx) = &h.context {
                st.config_status = "verifying".to_string();
                ctx.broadcast_otp(otp);
            }
        }
        st.status()
    }

    pub fn configure_and_connect(
        sub_id: i32,
        fs_root_dir: &str,
        ims_xml: &str,
        rcs_xml: &str,
    ) -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Runtime not available");
        };
        let mut h = lock.lock().unwrap();
        let ctx = ensure_context(&mut h, fs_root_dir);
        let rt = Arc::clone(&h.rt);
        let shared = Arc::clone(&h.shared);

        let generation = {
            let mut st = shared.lock().unwrap();
            st.generation += 1;
            st.generation
        };
        if let Some(old) = h.engine.take() {
            old.disconnect(Arc::clone(&rt));
        }

        let shared_state = Arc::clone(&shared);
        let shared_msg = Arc::clone(&shared);
        let mut engine = RcsEngine::new(
            sub_id,
            Arc::clone(&rt),
            ctx,
            move |reg_state| {
                let mut st = shared_state.lock().unwrap();
                if st.generation != generation {
                    return;
                }
                st.registration = match reg_state {
                    RcsEngineRegistrationState::NONE => "disconnected".to_string(),
                    RcsEngineRegistrationState::AUTHENTICATED(_) => "authenticated".to_string(),
                    RcsEngineRegistrationState::MAINTAINED(_) => "connected".to_string(),
                };
                drop(st);
                changed(false);
            },
            move |_svc_type,
                  _session,
                  contact_uri,
                  _content_type,
                  content_body,
                  imdn,
                  _date,
                  cpim_from| {
                let mut st = shared_msg.lock().unwrap();
                if st.generation != generation {
                    return;
                }
                let sender = cpim_from
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or(contact_uri)
                    .to_string();
                if !st.receive(sub_id, sender, imdn, content_body) {
                    return;
                }
                drop(st);
                changed(true);
            },
            move |_conf, _sdp, _receiver| {},
        );

        shared.lock().unwrap().registration = "connecting".to_string();
        engine.configure(ims_xml.to_string(), rcs_xml.to_string());
        engine.connect(Arc::clone(&rt));
        h.engine = Some(engine);

        let mut st = shared.lock().unwrap();
        st.ims_config = ims_xml.to_string();
        st.rcs_config = rcs_xml.to_string();
        st.last_error.clear();
        st.status()
    }

    pub fn disconnect() -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Runtime not available");
        };
        let mut h = lock.lock().unwrap();
        let rt = Arc::clone(&h.rt);
        if let Some(engine) = h.engine.take() {
            engine.disconnect(rt);
        }
        // A late callback from a previous engine must never register a new SIM.
        h.shared = Arc::new(Mutex::new(SharedState::default()));
        h.context = None;
        let st = h.shared.lock().unwrap();
        st.status()
    }

    pub fn send_message(recipient: &str, text: &str) -> Result<RcsMessage, String> {
        let lock = holder()?;
        let h = lock.lock().unwrap();
        let engine = h
            .engine
            .as_ref()
            .ok_or_else(|| "RCS engine not connected".to_string())?;
        let shared = Arc::clone(&h.shared);
        let msg = {
            let mut st = shared.lock().unwrap();
            if st.registration != "connected" {
                return Err("Wait for carrier registration".into());
            }
            st.push_message(
                recipient.to_string(),
                text.to_string(),
                true,
                "sending".to_string(),
            )
        };
        let msg_id = msg.id.clone();
        let shared_cb = Arc::clone(&shared);
        engine.send_message(
            "text/plain",
            text,
            recipient,
            RecipientType::Contact,
            move |code, _reason| {
                let mut st = shared_cb.lock().unwrap();
                if !st.complete(&msg_id, code) {
                    return;
                }
                drop(st);
                changed(false);
            },
            &h.rt,
        );
        Ok(msg)
    }

    pub fn status() -> RcsStatus {
        let Ok(lock) = holder() else {
            return error_status("Runtime not available");
        };
        let h = lock.lock().unwrap();
        let st = h.shared.lock().unwrap();
        st.status()
    }

    pub fn messages() -> Vec<RcsMessage> {
        let Ok(lock) = holder() else {
            return Vec::new();
        };
        let h = lock.lock().unwrap();
        let st = h.shared.lock().unwrap();
        st.messages.iter().cloned().collect()
    }

    fn error_status(msg: &str) -> RcsStatus {
        RcsStatus {
            available: true,
            state: "error".to_string(),
            config_status: "error".to_string(),
            ims_config: String::new(),
            rcs_config: String::new(),
            last_error: msg.to_string(),
        }
    }
}

#[cfg(not(feature = "rcs"))]
mod backend {
    use super::*;

    fn disabled_status() -> RcsStatus {
        RcsStatus {
            available: false,
            state: "disabled".to_string(),
            config_status: "disabled".to_string(),
            ims_config: String::new(),
            rcs_config: String::new(),
            last_error: "Built without --features rcs".to_string(),
        }
    }

    pub fn init(_fs_root_dir: &str) -> RcsStatus {
        disabled_status()
    }

    pub fn start_config(
        _sub_id: i32,
        _mcc: u16,
        _mnc: u16,
        _imsi: &str,
        _imei: &str,
        _msisdn: &str,
        _fs_root_dir: &str,
    ) -> RcsStatus {
        disabled_status()
    }

    pub fn input_otp(_otp: &str) -> RcsStatus {
        disabled_status()
    }

    pub fn configure_and_connect(
        _sub_id: i32,
        _fs_root_dir: &str,
        _ims_xml: &str,
        _rcs_xml: &str,
    ) -> RcsStatus {
        disabled_status()
    }

    pub fn disconnect() -> RcsStatus {
        disabled_status()
    }

    pub fn send_message(_recipient: &str, _text: &str) -> Result<RcsMessage, String> {
        Err("Built without --features rcs".to_string())
    }

    pub fn status() -> RcsStatus {
        disabled_status()
    }

    pub fn messages() -> Vec<RcsMessage> {
        Vec::new()
    }
}

fn get_str(env: &mut JNIEnv, s: JString) -> String {
    env.get_string(&s).map(|v| v.into()).unwrap_or_default()
}

fn to_jstring(env: &JNIEnv, value: &str) -> jstring {
    env.new_string(value)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn json_string<T: Serialize>(value: &T) -> String {
    serde_json::to_string(value).unwrap_or_else(|_| "{}".to_string())
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeAvailable(
    _env: JNIEnv,
    _cls: JClass,
) -> jboolean {
    if cfg!(feature = "rcs") {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeInit(
    mut env: JNIEnv,
    _receiver: jni::objects::JObject,
    fs_root_dir: JString,
) -> jstring {
    #[cfg(feature = "rcs")]
    backend::events(&env, &_receiver);
    let root = get_str(&mut env, fs_root_dir);
    let st = backend::init(&root);
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeStartAutoConfig(
    mut env: JNIEnv,
    _cls: JClass,
    sub_id: jint,
    mcc: jint,
    mnc: jint,
    imsi: JString,
    imei: JString,
    msisdn: JString,
    fs_root_dir: JString,
) -> jstring {
    let imsi = get_str(&mut env, imsi);
    let imei = get_str(&mut env, imei);
    let msisdn = get_str(&mut env, msisdn);
    let root = get_str(&mut env, fs_root_dir);
    let st = backend::start_config(
        sub_id,
        mcc.clamp(0, u16::MAX as i32) as u16,
        mnc.clamp(0, u16::MAX as i32) as u16,
        &imsi,
        &imei,
        &msisdn,
        &root,
    );
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeInputOtp(
    mut env: JNIEnv,
    _cls: JClass,
    otp: JString,
) -> jstring {
    let otp = get_str(&mut env, otp);
    let st = backend::input_otp(&otp);
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeConfigureAndConnect(
    mut env: JNIEnv,
    _cls: JClass,
    sub_id: jint,
    fs_root_dir: JString,
    ims_xml: JString,
    rcs_xml: JString,
) -> jstring {
    let root = get_str(&mut env, fs_root_dir);
    let ims = get_str(&mut env, ims_xml);
    let rcs = get_str(&mut env, rcs_xml);
    let st = backend::configure_and_connect(sub_id, &root, &ims, &rcs);
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeDisconnect(
    env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let st = backend::disconnect();
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeStatus(
    env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let st = backend::status();
    to_jstring(&env, &json_string(&st))
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeSendMessage(
    mut env: JNIEnv,
    _cls: JClass,
    recipient: JString,
    text: JString,
) -> jstring {
    let recipient = get_str(&mut env, recipient);
    let text = get_str(&mut env, text);
    let out = match backend::send_message(&recipient, &text) {
        Ok(msg) => serde_json::json!({ "ok": true, "message": msg }).to_string(),
        Err(err) => serde_json::json!({ "ok": false, "error": err }).to_string(),
    };
    to_jstring(&env, &out)
}

#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeMessagesJson(
    env: JNIEnv,
    _cls: JClass,
) -> jstring {
    let msgs = backend::messages();
    to_jstring(&env, &json_string(&msgs))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn duplicate_replays_are_scoped_to_sender() {
        let mut st = SharedState::default();
        assert!(st.accept_incoming(1, "a", "id"));
        assert!(!st.accept_incoming(1, "a", "id"));
        assert!(st.accept_incoming(1, "b", "id"));
        assert!(st.accept_incoming(1, "a", ""));
        assert!(st.accept_incoming(1, "a", ""));
        for n in 0..MAX_MESSAGES {
            assert!(st.accept_incoming(1, "a", &n.to_string()));
        }
        assert!(st.accept_incoming(1, "a", "id"));
    }

    #[test]
    fn receipt_survives_serialization_and_is_scoped_to_sim_and_sender() {
        let mut state = SharedState::default();
        assert!(state.receive(1, "a".into(), "receipt", "text"));
        assert!(!state.receive(1, "a".into(), "receipt", "text"));
        assert!(state.receive(2, "a".into(), "receipt", "text"));
        assert!(state.receive(1, "b".into(), "receipt", "text"));
        let row = serde_json::to_value(&state.messages[0]).unwrap();
        assert_eq!(row["receipt"], serde_json::json!([1, "receipt"]));
        assert!(!row["id"].as_str().unwrap().contains("receipt"));
        assert!(state.receive(1, "a".into(), "", "text"));
        assert!(state.messages.back().unwrap().receipt.is_none());
    }

    #[test]
    fn restart_and_late_replies_do_not_overwrite_messages() {
        let send = |st: &mut SharedState| {
            st.push_message("a".into(), "text".into(), true, "sending".into()).id
        };
        let old = send(&mut SharedState::default());
        let mut state = SharedState::default();
        let new = send(&mut state);
        assert_ne!(old, new);
        assert!(!state.complete(&old, 200));
        assert!(!state.complete(&new, 180));
        assert!(state.complete(&new, 408));
        assert_eq!(state.messages[0].status, "Delivery unknown");
        assert!(state.complete(&new, 202));
        assert!(!state.complete(&new, 403));
        assert_eq!(state.messages[0].status, "sent");
        let failed = send(&mut state);
        assert!(state.complete(&failed, 403));
        assert!(!state.complete(&failed, 200));
        assert_eq!(state.messages[1].status, "Failed (403)");
    }

    #[test]
    fn shared_state_caps_message_history() {
        let mut st = SharedState::default();
        for i in 0..(MAX_MESSAGES + 10) {
            st.push_message(
                "tel:+15550001".into(),
                format!("msg-{i}"),
                true,
                "sent".into(),
            );
        }
        assert_eq!(st.messages.len(), MAX_MESSAGES);
        assert_eq!(st.messages.front().unwrap().text, "msg-10");
    }

    #[test]
    fn feature_flag_controls_availability() {
        let st = backend::status();
        assert_eq!(st.available, cfg!(feature = "rcs"));
    }

    #[test]
    fn send_without_connection_returns_error() {
        assert!(backend::send_message("tel:+15550001", "hi").is_err());
    }
}

#[cfg(all(feature = "rcs", target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_org_moqui_mobile_RcsNative_nativeNetwork(
    mut env: JNIEnv,
    _cls: JClass,
    cellular: jboolean,
    servers: JString,
) {
    rust_rcs_core::ffi::net_ctrl::update_network(cellular == JNI_TRUE, &get_str(&mut env, servers));
}
