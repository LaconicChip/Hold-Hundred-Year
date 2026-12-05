package com.holdhundredyear.web;

import com.holdhundredyear.common.R;
import com.holdhundredyear.game.model.dto.RuntimeInfoDTO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;

/**
 * 运行时信息（匿名可达，和存档架一起放行）：给"手机一起玩"一个能直接抄的地址。
 *
 * <p>便携版与 mvnw 版共用同一套前端；手机连同一个 Wi-Fi 后打开
 * {@code http://<电脑内网IP>:<端口>} 就能看到同一张存档架。只列内网 IPv4，
 * 不列回环/虚拟网卡/169.254 链路本地地址，避免把玩家带到一个打不开的地址。
 */
@RestController
@RequestMapping("/api/runtime")
public class RuntimeController {

    private final int port;
    private final boolean portable;

    public RuntimeController(@Value("${server.port:8080}") int port,
                             @Value("${spring.profiles.active:}") String profiles) {
        this.port = port;
        this.portable = profiles != null && profiles.contains("portable");
    }

    @GetMapping("/info")
    public R<RuntimeInfoDTO> info() {
        return R.ok(new RuntimeInfoDTO(port, portable, lanUrls(port)));
    }

    /**
     * 虚拟/隧道网卡名关键字（小写匹配）。
     *
     * <p>{@code NetworkInterface.isVirtual()} 在 Windows 上识别不出 VMware/VirtualBox/Hyper-V
     * 的宿主网卡——实测这台机器上 VMware 的 192.168.188.1 与真实网卡 192.168.31.161 都被列出来，
     * 字典序排序后虚拟网卡排在前面，手机照着第一个地址根本打不开。所以按名字再滤一遍。
     */
    private static final List<String> VIRTUAL_NIC_KEYWORDS = List.of(
            "vmware", "vmnet", "virtualbox", "vbox", "hyper-v", "vethernet", "wsl",
            "docker", "bluetooth", "蓝牙", "loopback", "tap", "tun", "teredo", "isatap",
            "miniport", "npcap");

    /** 本机内网 IPv4 → http 地址，滤掉虚拟网卡，家用网段优先，去重。 */
    static List<String> lanUrls(int port) {
        List<String> urls = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nic = interfaces.nextElement();
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
                    continue;
                }
                String nicName = nic.getName() == null ? "" : nic.getName().toLowerCase();
                String displayName = nic.getDisplayName() == null ? "" : nic.getDisplayName().toLowerCase();
                boolean virtual = VIRTUAL_NIC_KEYWORDS.stream()
                        .anyMatch(k -> nicName.contains(k) || displayName.contains(k));
                if (virtual) {
                    continue;
                }
                Enumeration<InetAddress> addresses = nic.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()
                            && !address.getHostAddress().startsWith("169.254.")) {
                        urls.add("http://" + address.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (SocketException ignored) {
            // 网卡枚举失败时返回空列表，前端仍可提示玩家去跑 game.cmd lan
        }
        // 家用网段优先：192.168.x 最常见（家用路由默认），其次 10.x，再次 172.16~31.x
        urls.sort(Comparator.comparingInt(RuntimeController::lanRank).thenComparing(Comparator.naturalOrder()));
        return urls.stream().distinct().toList();
    }

    /** 家用网段优先级：192.168.x → 0，10.x → 1，172.16~31.x → 2，其他 → 3。 */
    private static int lanRank(String url) {
        String host = url.substring("http://".length(), url.lastIndexOf(':'));
        if (host.startsWith("192.168.")) {
            return 0;
        }
        if (host.startsWith("10.")) {
            return 1;
        }
        if (host.startsWith("172.")) {
            return 2;
        }
        return 3;
    }
}
