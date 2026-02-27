window.AETHERIS_CONFIG = {
  environment: {
    mode: "local",
    selected: "local",
    devHosts: ["localhost", "127.0.0.1"]
  },
  servers: {
    local: {
      host: "127.0.0.1",
      port: 25565
    },
    prod: {
      host: "play.aetheris.fr",
      port: 25565
    }
  },
  links: {
    downloadExe: "https://aetheris.fr/downloads/AetherisLauncher.exe",
    downloadJar: "https://aetheris.fr/downloads/AetherisLauncher.jar",
    support: "https://aetheris.fr/support",
    discord: "https://discord.gg/aetheris",
    contactMail: "mailto:support@aetheris.fr"
  },
  announcements: [
    "Nouveau mode: SkyRush disponible ce week-end.",
    "Tournoi PvP samedi 21h, recompenses exclusives.",
    "Patch launcher 1.0.1: performance et stabilite ameliorees."
  ],
  leaderboard: [
    { rank: 1, player: "AetherKing", points: 12840, wins: 214 },
    { rank: 2, player: "NovaBlade", points: 12110, wins: 198 },
    { rank: 3, player: "LumaFox", points: 11620, wins: 176 },
    { rank: 4, player: "HexaFlow", points: 11040, wins: 160 },
    { rank: 5, player: "PyroMint", points: 10580, wins: 148 }
  ],
  fakeApi: {
    minPing: 18,
    maxPing: 62,
    minPlayers: 180,
    maxPlayers: 420
  },
  api: {
    mode: "real",
    refreshMs: 5000,
    timeoutMs: 5000,
    providers: [
      "https://api.mcstatus.io/v2/status/java/{address}",
      "https://api.mcsrvstat.us/3/{address}"
    ]
  },
  content: {
    mode: "real",
    refreshMs: 60000,
    timeoutMs: 5000,
    endpoints: {
      news: "data/news.json",
      leaderboard: "data/leaderboard.json"
    }
  }
};
