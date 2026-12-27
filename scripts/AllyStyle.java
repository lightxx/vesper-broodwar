/** LAN hosts default to defense. The original, independently attacking policy remains available. */
enum AllyStyle {
    DEFENSE(30, 3), FULL(39, 6);
    final int probes, gateways;
    int defensiveArmy(int losses) {
        return 24 + Math.min(24, losses/4*2);
    }
    int productionLimit(int workers, int losses) {
        if (workers < 24) return 2;
        if (workers < 30) return 3;
        if (this==FULL) return workers < 36 ? 4 : gateways;
        return gateways + (losses>=12 ? 1:0) + (losses>=36 ? 1:0);
    }
    AllyStyle(int probes, int gateways) {
        this.probes = probes;
        this.gateways = gateways;
    }
}
