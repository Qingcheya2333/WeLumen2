package com.example.dx.infra

object DxConstants {
    const val MODULE_PACKAGE = "com.example.dx.opensource"
    const val MODULE_VERSION = "1.0.5"
    const val ACTION_MOUNT_STATUS = "com.example.dx.opensource.ACTION_MOUNT_STATUS"
    const val ACTION_REQUEST_MOUNT_STATUS = "com.example.dx.opensource.ACTION_REQUEST_MOUNT_STATUS"
    const val EXTRA_PAYLOAD_JSON = "dx_mount_payload_json"

    private const val HOST_PACKAGE = "com.tencent.mm"
    private const val PUSH_PROCESS = "com.tencent.mm:push"

    fun isHostPackage(pkg: String?): Boolean = pkg == HOST_PACKAGE

    fun isPushProcess(proc: String?): Boolean = proc == PUSH_PROCESS

    fun hostPackage(): String = HOST_PACKAGE

    fun pushProcess(): String = PUSH_PROCESS
}
