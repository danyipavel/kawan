/**
 * Shared kernel used by every module: errors, security, tenancy (TenantTx/PlatformTx), audit, crypto, web, time,
 * notifications, i18n, jobs, rate limiting and resettable state. An open module: all its packages are API.
 * See backend/README-dev.md.
 */
@org.springframework.modulith.ApplicationModule(type = org.springframework.modulith.ApplicationModule.Type.OPEN)
package app.kawan.shared;
