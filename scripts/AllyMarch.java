/** A single leg of a mission, sampled once per tactical scan. Positions are pixels. */
final class AllyMarch {
    static final int SECOND=24, RADIUS=8*32, STALL=25*SECOND;
    enum State { WAITING, MOVING, ARRIVED, BLOCKED, CANCELED }
    final int start;
    private int best=Integer.MAX_VALUE, improved;
    private State state=State.WAITING;
    private int reached=-1;

    AllyMarch(int departure) { start=improved=departure; }

    static int eta(int remainingPixels,double pixelsPerFrame) {
        if (remainingPixels<0 || !(pixelsPerFrame>0)) return -1;
        return (int)Math.ceil(Math.max(0,remainingPixels-RADIUS)/pixelsPerFrame);
    }

    static int delay(int slowestTravelFrames,int ownTravelFrames) {
        return ownTravelFrames<0 ? 0 : Math.max(0,slowestTravelFrames-ownTravelFrames);
    }

    State state() { return state; }
    int arrivedAt() { return reached; }

    // Route distance measures progress around obstacles. Only proximity to the real
    // objective can confirm arrival. Tiny movements in a jam do not reset the timer.
    State sample(int frame,int routeDistance,boolean inside) {
        if (frame<start || (state!=State.WAITING && state!=State.MOVING)) return state;
        if (inside) return observedArrival(frame);
        if (routeDistance>=0 && routeDistance<=best-32) {
            best=routeDistance;
            improved=frame;
        }
        return state=frame-improved>=STALL ? State.BLOCKED : State.MOVING;
    }

    State observedArrival(int frame) {
        if (state==State.WAITING || state==State.MOVING) {
            reached=frame;
            state=State.ARRIVED;
        }
        return state;
    }

    // Retain the completed leg's measurements, track the return independently.
    AllyMarch recall(int frame) {
        if (state==State.WAITING || state==State.MOVING) state=State.CANCELED;
        return new AllyMarch(frame);
    }
}
