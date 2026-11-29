package dev.micbypass.system

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.micbypass.R
import dev.micbypass.core.BtProfile
import dev.micbypass.core.ConnectionPolicy
import dev.micbypass.core.ProfileKey
import java.util.concurrent.ConcurrentHashMap

data class BondedDevice(
    val address: String,
    val name: String,
    val aclConnected: Boolean,
    /** profile -> BluetoothProfile.STATE_*；proxy 未就绪时缺省 */
    val states: Map<BtProfile, Int>,
    /** A2DP 只读展示，用来确认屏蔽后媒体通道仍在；proxy 未就绪时为 null */
    val a2dpState: Int?,
    val policies: Map<BtProfile, Int>,
)

class BluetoothController(private val context: Context) {
    private val adapter: BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter
    private val proxies = ConcurrentHashMap<BtProfile, BluetoothProfile>()

    @Volatile
    private var a2dp: BluetoothProfile? = null

    // getProfileProxy 是异步的；轮询期间避免重复申请同一个 proxy
    private val requested = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    var onProxyChanged: (() -> Unit)? = null

    val supportedProfiles: List<BtProfile> = BtProfile.entries.filter {
        it != BtProfile.LE_AUDIO || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }

    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED

    fun isReady(profile: BtProfile) = proxies.containsKey(profile)

    fun ensureProxies() {
        val adapter = adapter ?: return
        if (!hasPermission()) return
        if (a2dp == null) {
            request(adapter, BluetoothProfile.A2DP, onConnected = { a2dp = it }, onDisconnected = { a2dp = null })
        }
        supportedProfiles.filterNot { proxies.containsKey(it) }.forEach { profile ->
            request(
                adapter,
                profile.id,
                onConnected = {
                    proxies[profile] = it
                    onProxyChanged?.invoke()
                },
                onDisconnected = {
                    proxies.remove(profile)
                    onProxyChanged?.invoke()
                },
            )
        }
    }

    private fun request(
        adapter: BluetoothAdapter,
        id: Int,
        onConnected: (BluetoothProfile) -> Unit,
        onDisconnected: () -> Unit,
    ) {
        if (!requested.add(id)) return
        val listener = object : BluetoothProfile.ServiceListener {
            private var bound: BluetoothProfile? = null

            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                bound = proxy
                onConnected(proxy)
            }

            // 框架会让旧 proxy 自动重连；要重新申请就先关掉它，保证每个 profile 只有一个绑定
            override fun onServiceDisconnected(profile: Int) {
                bound?.let { old -> runCatching { adapter.closeProfileProxy(id, old) } }
                bound = null
                onDisconnected()
                requested.remove(id)
            }
        }
        // 申请失败（返回 false 或抛异常）时允许下一轮重试
        if (runCatching { adapter.getProfileProxy(context, listener, id) }.getOrDefault(false) != true) requested.remove(id)
    }

    fun bondedAddresses(): Set<String> = bonded().orEmpty().map { it.address }.toSet()

    fun bondedDevices(): List<BondedDevice> = bonded().orEmpty().map { device ->
        BondedDevice(
            address = device.address,
            name = nameOf(device),
            aclConnected = isAclConnected(device),
            states = supportedProfiles.mapNotNull { p ->
                proxies[p]?.let { proxy -> runCatching { proxy.getConnectionState(device) }.getOrNull()?.let { p to it } }
            }.toMap(),
            a2dpState = a2dp?.let { proxy -> runCatching { proxy.getConnectionState(device) }.getOrNull() },
            policies = supportedProfiles.mapNotNull { p -> getPolicy(device, p)?.let { p to it } }.toMap(),
        )
    }.sortedWith(compareByDescending<BondedDevice> { it.aclConnected }.thenBy { it.name })

    /**
     * 修改前的原始策略。读取失败或 proxy 未就绪返回 null：不能当成 UNKNOWN，
     * 否则恢复时会按“允许”处理，打开用户原本禁用的通道。
     */
    fun currentPolicy(key: ProfileKey): Int? {
        val device = device(key.address) ?: return null
        if (!isReady(key.profile)) return null
        return getPolicy(device, key.profile)
    }

    /** 调用方须先把 [currentPolicy] 落盘，再调用本方法。 */
    fun forbid(key: ProfileKey): Boolean {
        val device = device(key.address) ?: return false
        if (!isReady(key.profile)) return false
        if (!setPolicy(device, key.profile, ConnectionPolicy.FORBIDDEN)) return false
        // R+ 设为 FORBIDDEN 时协议栈会自行断开；Q 的 setPriority 不会，所以显式断开一次
        invokeOnProxy(key.profile, "disconnect", device)
        return true
    }

    fun restore(key: ProfileKey, policy: Int): Boolean {
        val device = device(key.address) ?: return false
        if (!isReady(key.profile)) return false
        if (!setPolicy(device, key.profile, policy)) return false
        if (policy == ConnectionPolicy.ALLOWED && isAclConnected(device)) {
            invokeOnProxy(key.profile, "connect", device)
        }
        return true
    }

    /** @return null 表示无法确认（无权限、蓝牙关闭或查询出错），调用方不能据此认定已取消配对 */
    fun isBonded(address: String): Boolean? = bonded()?.any { it.address == address }

    /** 蓝牙未开启时系统返回空集合，与“确实没有配对设备”无法区分，统一视为未知 */
    private fun bonded(): Set<BluetoothDevice>? {
        if (!hasPermission()) return null
        val adapter = adapter ?: return null
        return try {
            if (!adapter.isEnabled) null else adapter.bondedDevices
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun nameOf(device: BluetoothDevice): String = try {
        device.name ?: device.address
    } catch (_: SecurityException) {
        device.address
    }

    private fun device(address: String): BluetoothDevice? =
        runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    private fun isAclConnected(device: BluetoothDevice): Boolean =
        Reflect.call(device, "isConnected").getOrNull() as? Boolean ?: false

    private fun getPolicy(device: BluetoothDevice, profile: BtProfile): Int? {
        val proxy = proxies[profile] ?: return null
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "getConnectionPolicy" else "getPriority"
        return Reflect.call(proxy, name, BluetoothDevice::class.java to device).getOrNull() as? Int
    }

    private fun setPolicy(device: BluetoothDevice, profile: BtProfile, policy: Int): Boolean {
        val proxy = proxies[profile] ?: return false
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "setConnectionPolicy" else "setPriority"
        return Reflect.call(proxy, name, BluetoothDevice::class.java to device, Int::class.javaPrimitiveType!! to policy)
            .onFailure { EventLog.add(context.getString(R.string.log_bt_call_failed, "$name(${profile.name})", "${it.javaClass.simpleName} ${it.message.orEmpty()}".trim())) }
            .getOrNull() as? Boolean ?: false
    }

    private fun invokeOnProxy(profile: BtProfile, name: String, device: BluetoothDevice) {
        val proxy = proxies[profile] ?: return
        Reflect.call(proxy, name, BluetoothDevice::class.java to device)
    }
}
