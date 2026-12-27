package dev.shelt33r.pulsefx.privileged;

interface IPulseFxPrivilegedBridge {
    String getPrivilegeType();
    int getUid();
    boolean grantAudioCapturePermissions(String packageName);
    boolean setAllowCaptureByNoneBypass(boolean enabled, String packageName);
    String getAudioPolicyDiagnostics();
    void destroy();
}
