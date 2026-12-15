// Android supplies the active transport and DNS servers through ConnectivityManager.
// Use the portable Tokio/rustls stack. No privileged socket or SIM APIs.
use std::{
    net::{IpAddr, SocketAddr},
    sync::RwLock,
};
#[derive(Clone)]
pub struct Network {
    cellular: bool,
    servers: Vec<SocketAddr>,
}
static ACTIVE: RwLock<Option<Network>> = RwLock::new(None);

pub fn update_network(cellular: bool, addresses: &str) {
    let servers: Vec<_> = addresses
        .split_whitespace()
        .filter_map(|s| s.parse::<IpAddr>().ok())
        .map(|ip| SocketAddr::new(ip, 53))
        .collect();
    *ACTIVE.write().unwrap() = (!servers.is_empty()).then_some(Network { cellular, servers });
}
pub fn get_active_network_info() -> Option<Network> {
    ACTIVE.read().unwrap().clone()
}
pub fn get_network_type(info: &Network) -> i32 {
    if info.cellular {
        2
    } else {
        0
    }
}
pub fn get_dns_info(info: &Network) -> Option<Vec<SocketAddr>> {
    Some(info.servers.clone())
}
pub fn get_dns_servers(info: &Vec<SocketAddr>) -> Vec<SocketAddr> {
    info.clone()
}
pub fn get_active_dns_servers() -> Vec<SocketAddr> {
    get_active_network_info()
        .map(|n| n.servers)
        .unwrap_or_default()
}
