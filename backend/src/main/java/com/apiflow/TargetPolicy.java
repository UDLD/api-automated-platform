package com.apiflow;

import java.net.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TargetPolicy {

  private final Set<String> hosts;

  public TargetPolicy(@Value("${platform.allowed-hosts}") String allowed) {
    hosts = new HashSet<>(Arrays.asList(allowed.split(",")));
  }

  public void validate(URI uri) {
    if (
      !Set.of("http", "https").contains(uri.getScheme()) ||
      uri.getUserInfo() != null ||
      uri.getHost() == null
    ) throw new IllegalArgumentException("只允许无内嵌凭据的 HTTP(S) 地址");
    if (!hosts.contains(uri.getHost())) throw new IllegalArgumentException(
      "目标主机未授权，请配置 ALLOWED_HOSTS: " + uri.getHost()
    );
    try {
      for (InetAddress a : InetAddress.getAllByName(uri.getHost()))
        if (
          a.isLinkLocalAddress() ||
          a.isMulticastAddress() ||
          a.isAnyLocalAddress()
        ) throw new IllegalArgumentException(
          "禁止访问元数据、链路本地或通配地址"
        );
    } catch (UnknownHostException e) {
      throw new IllegalArgumentException("目标地址解析失败");
    }
  }
}
