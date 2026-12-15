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
