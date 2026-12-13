package kr.personalagent.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

public final class NetworkStatus {
    private NetworkStatus() {}

    public static String label(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return "네트워크 확인 불가";
        Network network = manager.getActiveNetwork();
        if (network == null) return "오프라인";
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        if (capabilities == null) return "네트워크 확인 불가";
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return "인터넷 없음";
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "모바일 데이터 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "유선 연결";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN 연결";
        return "인터넷 연결";
    }

    /** Short label for download progress: "Wi-Fi", "데이터", "유선", "VPN", "인터넷". */
    public static String shortLabel(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return "인터넷";
        Network network = manager.getActiveNetwork();
        if (network == null) return "인터넷";
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        if (capabilities == null) return "인터넷";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "데이터";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "유선";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
        return "인터넷";
    }

    /** Short label with the right Korean particle: "Wi-Fi로", "데이터로", "유선으로", ... */
    public static String viaLabel(Context context) {
        String label = shortLabel(context);
        if ("Wi-Fi".equals(label) || "데이터".equals(label)) return label + "로";
        return label + "으로";
    }

    public static boolean isOnline(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return false;
        Network network = manager.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
}
