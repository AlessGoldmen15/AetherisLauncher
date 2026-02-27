document.querySelectorAll("[data-year]").forEach((el) => {
  el.textContent = new Date().getFullYear();
});

const cfg = window.AETHERIS_CONFIG || { links: {} };
const resolveServerConfig = () => {
  const envCfg = cfg.environment || {};
  const servers = cfg.servers || {};
  const devHosts = Array.isArray(envCfg.devHosts) ? envCfg.devHosts : ["localhost", "127.0.0.1"];
  const mode = envCfg.mode || "auto";
  const currentHost = window.location.hostname || "";
  let key = "prod";

  if (mode === "local") {
    key = "local";
  } else if (mode === "prod") {
    key = "prod";
  } else {
    key = devHosts.includes(currentHost) ? "local" : "prod";
  }

  const selectedByKey = servers[key];
  const selectedByName = servers[envCfg.selected];
  return selectedByKey || selectedByName || servers.prod || servers.local || { host: "play.aetheris.fr", port: 25565 };
};

const serverCfgGlobal = resolveServerConfig();
const serverHostGlobal = serverCfgGlobal.host || "play.aetheris.fr";
const serverPortGlobal = Number.isFinite(serverCfgGlobal.port) ? serverCfgGlobal.port : 25565;
const serverAddressGlobal = `${serverHostGlobal}:${serverPortGlobal}`;

document.querySelectorAll("[data-server-address]").forEach((el) => {
  el.textContent = serverAddressGlobal;
});

document.querySelectorAll("[data-link]").forEach((el) => {
  const key = el.getAttribute("data-link");
  const url = cfg.links[key];
  if (!url) {
    return;
  }
  el.setAttribute("href", url);
});

const contentCfg = cfg.content || {};
const contentMode = contentCfg.mode === "real" ? "real" : "fake";
const contentTimeoutMs = Number.isFinite(contentCfg.timeoutMs) ? contentCfg.timeoutMs : 5000;
const contentRefreshMs = Number.isFinite(contentCfg.refreshMs) ? contentCfg.refreshMs : 60000;
const contentEndpoints = contentCfg.endpoints || {};

const fetchJsonWithTimeout = async (url, timeoutMs) => {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { signal: controller.signal, cache: "no-store" });
    if (!res.ok) {
      throw new Error(`HTTP_${res.status}`);
    }
    return await res.json();
  } finally {
    clearTimeout(timer);
  }
};

const announceEl = document.querySelector("[data-announcement]");
let announceTimer = null;
let announceIdx = 0;
const renderAnnouncements = (items) => {
  if (!announceEl || !Array.isArray(items) || !items.length) {
    return;
  }
  if (announceTimer) {
    clearInterval(announceTimer);
  }
  announceIdx = 0;
  announceEl.textContent = items[announceIdx];
  announceTimer = setInterval(() => {
    announceIdx = (announceIdx + 1) % items.length;
    announceEl.classList.remove("announce-pop");
    void announceEl.offsetWidth;
    announceEl.classList.add("announce-pop");
    announceEl.textContent = items[announceIdx];
  }, 3600);
};

const boardBody = document.querySelector("[data-leaderboard-body]");
const renderLeaderboard = (rows) => {
  if (!boardBody || !Array.isArray(rows)) {
    return;
  }
  boardBody.innerHTML = rows
    .map(
      (entry) => `
      <tr>
        <td>#${Number(entry.rank) || "-"}</td>
        <td>${entry.player || "Inconnu"}</td>
        <td>${Number(entry.points || 0).toLocaleString("fr-FR")}</td>
        <td>${Number(entry.wins || 0)}</td>
      </tr>
    `
    )
    .join("");
};

const loadContentReal = async () => {
  const newsUrl = contentEndpoints.news;
  const boardUrl = contentEndpoints.leaderboard;
  const jobs = [];
  if (newsUrl) {
    jobs.push(
      fetchJsonWithTimeout(newsUrl, contentTimeoutMs)
        .then((json) => ({ type: "news", data: json }))
        .catch(() => ({ type: "news", data: null }))
    );
  }
  if (boardUrl) {
    jobs.push(
      fetchJsonWithTimeout(boardUrl, contentTimeoutMs)
        .then((json) => ({ type: "leaderboard", data: json }))
        .catch(() => ({ type: "leaderboard", data: null }))
    );
  }
  const results = await Promise.all(jobs);
  for (const item of results) {
    if (item.type === "news") {
      const live = item?.data?.announcements;
      if (Array.isArray(live) && live.length) {
        renderAnnouncements(live);
      } else {
        renderAnnouncements(cfg.announcements || []);
      }
    }
    if (item.type === "leaderboard") {
      const live = item?.data?.leaderboard;
      if (Array.isArray(live) && live.length) {
        renderLeaderboard(live);
      } else {
        renderLeaderboard(cfg.leaderboard || []);
      }
    }
  }
};

const loadContentFallback = () => {
  renderAnnouncements(cfg.announcements || []);
  renderLeaderboard(cfg.leaderboard || []);
};

if (contentMode === "real") {
  loadContentReal().catch(loadContentFallback);
  setInterval(() => {
    loadContentReal().catch(() => {});
  }, contentRefreshMs);
} else {
  loadContentFallback();
}

const apiStatusEl = document.querySelector("[data-api-status]");
const apiPingEl = document.querySelector("[data-api-ping]");
const apiPlayersEl = document.querySelector("[data-api-players]");
const apiUptimeEl = document.querySelector("[data-api-uptime]");
const apiDotEl = document.querySelector("[data-api-dot]");

if (apiStatusEl && apiPingEl && apiPlayersEl && apiUptimeEl) {
  const fakeCfg = cfg.fakeApi || {};
  const realCfg = cfg.api || {};
  const host = serverHostGlobal;
  const port = serverPortGlobal;
  const address = `${host}:${port}`;

  const minPing = Number.isFinite(fakeCfg.minPing) ? fakeCfg.minPing : 20;
  const maxPing = Number.isFinite(fakeCfg.maxPing) ? fakeCfg.maxPing : 65;
  const minPlayers = Number.isFinite(fakeCfg.minPlayers) ? fakeCfg.minPlayers : 150;
  const maxPlayers = Number.isFinite(fakeCfg.maxPlayers) ? fakeCfg.maxPlayers : 450;
  const refreshMs = Number.isFinite(realCfg.refreshMs) ? realCfg.refreshMs : 20000;
  const timeoutMs = Number.isFinite(realCfg.timeoutMs) ? realCfg.timeoutMs : 5000;
  const providers = Array.isArray(realCfg.providers) ? realCfg.providers : [];
  const realMode = realCfg.mode === "real";

  let uptime = 99.93;

  const rand = (min, max) => Math.floor(Math.random() * (max - min + 1)) + min;
  const setDot = (online) => {
    if (!apiDotEl) {
      return;
    }
    apiDotEl.style.background = online ? "#37d883" : "#ffb020";
    apiDotEl.style.boxShadow = online
      ? "0 0 10px rgba(55, 216, 131, 0.8)"
      : "0 0 10px rgba(255, 176, 32, 0.8)";
  };

  const applyStatus = (status) => {
    const online = Boolean(status.online);
    const state = status.state || (online ? "ONLINE" : "OFFLINE");
    apiStatusEl.textContent = state;
    apiPingEl.textContent = Number.isFinite(status.pingMs) ? `${status.pingMs} ms` : "-- ms";
    if (Number.isFinite(status.playersOnline)) {
      const pOnline = status.playersOnline.toLocaleString("fr-FR");
      const pMax = Number.isFinite(status.playersMax)
        ? status.playersMax.toLocaleString("fr-FR")
        : "--";
      apiPlayersEl.textContent = `${pOnline}/${pMax}`;
    } else {
      apiPlayersEl.textContent = "--/--";
    }
    if (Number.isFinite(status.uptime)) {
      apiUptimeEl.textContent = `${status.uptime.toFixed(2)}%`;
    } else {
      apiUptimeEl.textContent = "--%";
    }
    setDot(state === "ONLINE");
  };

  const setUnavailable = () => {
    applyStatus({
      state: "INDISPONIBLE",
      online: false,
      pingMs: null,
      playersOnline: null,
      playersMax: null,
      uptime: null
    });
  };

  const updateFake = () => {
    const online = Math.random() > 0.08;
    const ping = rand(minPing, maxPing);
    const playersOnline = rand(minPlayers, maxPlayers);
    const playersMax = Math.max(playersOnline + rand(40, 120), playersOnline);
    uptime = Math.min(99.99, Math.max(99.5, uptime + (Math.random() * 0.06 - 0.03)));

    applyStatus({
      online,
      pingMs: ping,
      playersOnline,
      playersMax,
      uptime
    });
  };

  const parseProviderData = (json) => {
    if (json && typeof json === "object") {
      if (Object.prototype.hasOwnProperty.call(json, "online")) {
        return {
          online: Boolean(json.online),
          pingMs: Number.isFinite(json.latency) ? Number(json.latency) : null,
          playersOnline: Number.isFinite(json?.players?.online) ? Number(json.players.online) : null,
          playersMax: Number.isFinite(json?.players?.max) ? Number(json.players.max) : null,
          uptime: uptime
        };
      }
      if (Object.prototype.hasOwnProperty.call(json, "debug") || Object.prototype.hasOwnProperty.call(json, "hostname")) {
        return {
          online: Boolean(json.online),
          pingMs: null,
          playersOnline: Number.isFinite(json?.players?.online) ? Number(json.players.online) : null,
          playersMax: Number.isFinite(json?.players?.max) ? Number(json.players.max) : null,
          uptime: uptime
        };
      }
    }
    return null;
  };

  const fetchRealStatus = async () => {
    for (const provider of providers) {
      const url = String(provider || "").replace("{address}", address);
      if (!url.startsWith("http")) {
        continue;
      }
      try {
        const json = await fetchJsonWithTimeout(url, timeoutMs);
        const parsed = parseProviderData(json);
        if (parsed) {
          uptime = Math.min(99.99, Math.max(99.5, uptime + (Math.random() * 0.04 - 0.02)));
          parsed.uptime = uptime;
          return parsed;
        }
      } catch (_) {
        // Try next provider.
      }
    }
    throw new Error("ALL_PROVIDERS_FAILED");
  };

  const runRealOnce = async () => {
    try {
      const status = await fetchRealStatus();
      applyStatus(status);
    } catch (_) {
      setUnavailable();
    }
  };

  if (realMode && providers.length) {
    runRealOnce();
    setInterval(runRealOnce, refreshMs);
  } else {
    updateFake();
    setInterval(updateFake, 2200);
  }
}
