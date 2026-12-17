// Run against the patched carrier library built by build-jni. No network or SIM required.
use rust_rcs_client::provisioning::{
    ims_application::GetImsApplication, rcs_application::GetRcsApplication,
    wap_provisioning_doc::WapProvisioningDoc,
};

fn matches(id: &str, account: &str) -> bool {
    let xml = format!(r#"<wap-provisioningdoc>
        <characteristic type="application">
            <parm name="APPID" value="ap2002"/>
            <parm name="to-appref" value="line-a"/>
        </characteristic>
        <characteristic type="APPLICATION">
            <parm name="appid" value="{id}"/>
            <characteristic type="3gpp_ims">
                <characteristic type="ext">
                    <characteristic type="gsma">
                        <parm name="appref" value="{account}"/>
                    </characteristic>
                </characteristic>
            </characteristic>
        </characteristic>
    </wap-provisioningdoc>"#);
    let doc = &xml.parse::<WapProvisioningDoc>().unwrap();
    let app = doc.get_rcs_application().unwrap();
    doc.get_ims_application(app.get_to_app_ref()).is_some()
}

#[test]
fn accepts_both_ims_identifiers() {
    assert!(matches("urn:oma:mo:ext-3gpp-ims:1.0", "line-a"));
    assert!(matches("urn%3aoma%3amo%3aext-3gpp-ims%3a1.0", " line-a "));
}

#[test]
fn rejects_wrong_account_or_application() {
    assert!(!matches("urn:oma:mo:ext-3gpp-ims:1.0", "line-b"));
    assert!(!matches("urn:oma:mo:ext-3gpp-ims:1.0", "LINE-A"));
    assert!(!matches("urn:oma:mo:ext-3gpp-ims:2.0", "line-a"));
}

#[test]
fn searches_later_ims_blocks_without_crossing_accounts() {
    let block = |reference: &str| format!(r#"<characteristic type="APPLICATION">
        <parm name="AppID" value="urn:oma:mo:ext-3gpp-ims:1.0"/>
        <characteristic type="3GPP_IMS"><characteristic type="Ext"><characteristic type="GSMA">
        <parm name="AppRef" value="{reference}"/>
        </characteristic></characteristic></characteristic></characteristic>"#);
    let xml = format!("<wap-provisioningdoc>{}{}{}</wap-provisioningdoc>",
                      block("line-b"), block("line-a"), block(" "));
    let doc = &xml.parse::<WapProvisioningDoc>().unwrap();
    assert!(doc.get_ims_application("line-a").is_some());
    assert!(doc.get_ims_application("line-c").is_none());
    assert!(doc.get_ims_application(" ").is_none());
}

fn legacy_profile(reference: &str, extra: &str, mode: &str) -> WapProvisioningDoc {
    format!(r#"<wap-provisioningdoc>
    <characteristic type="APPLICATION"><parm name="AppID" value="ap2002"/>{extra}
        <characteristic type="IMS"><parm name="To-AppRef" value="primary"/></characteristic>
    </characteristic>
    <characteristic type="APPLICATION">
        <parm name="AppID" value="ap2001"/><parm name="AppRef" value="{reference}"/>
        <characteristic type="Public_User_Identity_List"><characteristic type="Public_user_identities">
            <parm name="Public_User_Identity1" value="sip:test@example.org"/>
        </characteristic></characteristic>
        <characteristic type="LBO_P-CSCF_Address"><characteristic type="LBO_P-CSCF_Addresses">
            <parm name="Address2" value="ignore.example.org"/>
            <parm name="Address1" value="proxy.example.org"/><parm name="AddressType1" value="FQDN"/>
        </characteristic></characteristic>
        <characteristic type="Ext"><parm name="rcsVolteSingleRegistration" value="{mode}"/></characteristic>
        <characteristic type="APPAUTH"><parm name="AuthType" value="Digest"/></characteristic>
    </characteristic></wap-provisioningdoc>"#).parse().unwrap()
}

#[test]
fn legacy_profile_preserves_identity_auth_and_paired_proxy() {
    use rust_rcs_client::provisioning::ims_application::ImsApplication;
    let doc = &legacy_profile("primary", "", "0");
    let app = doc.get_rcs_application().unwrap();
    assert_eq!(app.get_to_app_ref(), "primary");
    let normalized = doc.get_ims_application(app.get_to_app_ref()).unwrap().clone_characteristic();
    let account = ImsApplication::new(&normalized);
    assert_eq!(account.get_public_user_identity_list().collect::<Vec<_>>(), ["sip:test@example.org"]);
    assert_eq!(account.get_lbo_p_cscf_addresses().collect::<Vec<_>>(), [("proxy.example.org", "FQDN")]);
    assert_eq!(account.get_ims_gsma_extension().unwrap().get_info().auth_type, Some("Digest"));
}

#[test]
fn rejects_legacy_conflicts_and_shared_registration() {
    for doc in &[legacy_profile("other", "", "0"), legacy_profile("primary", "", "1"),
        legacy_profile("primary", r#"<parm name="To-AppRef" value="other"/>"#, "0")] {
        let app = doc.get_rcs_application().unwrap();
        assert!(doc.get_ims_application(app.get_to_app_ref()).is_none());
    }
}
