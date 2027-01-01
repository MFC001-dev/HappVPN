# HappVPN

VPN client for Windows and Android (Xray-core, IPv4-only).

| Platform | Version | Source archive |
|---|---|---|
| Windows | 1.0.43 | [HappVPN-windows-1.0.43-sources.zip](HappVPN-windows-1.0.43-sources.zip) |
| Android | 1.0.15 | [HappVPN-android-1.0.15-sources.zip](HappVPN-android-1.0.15-sources.zip) |

See the platform README inside each archive for build instructions. Private environment files, release signing keys, and local verification dumps are deliberately excluded. Demo nodes in the Windows source have been replaced with non-routable example hosts.

Installers will be available from Releases when published. Android signing uses the existing keystore (`happ` alias) and `HAPP_KEYSTORE_BASE64`, `HAPP_KEYSTORE_PASSWORD`, and `HAPP_KEY_PASSWORD` repository secrets. Never commit signing keys or passwords.
