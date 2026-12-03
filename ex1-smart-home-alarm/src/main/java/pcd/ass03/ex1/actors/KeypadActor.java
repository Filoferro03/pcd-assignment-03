package pcd.ass03.ex1.actors;

import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import pcd.ass03.ex1.model.Zone;

import java.util.Set;

public class KeypadActor {

    public sealed interface Command
            permits ArmFull, ArmPartial, Disarm, RequestStatus, WrappedResponse, WrappedStateInfo {}

    public record ArmFull(String pin) implements Command {}
    public record ArmPartial(String pin, Set<Zone> zones) implements Command {}
    public record Disarm(String pin) implements Command {}
    public record RequestStatus() implements Command {}

    private record WrappedResponse(AlarmControlUnit.Response response) implements Command {}
    private record WrappedStateInfo(AlarmControlUnit.StateInfo stateInfo) implements Command {}

    public static Behavior<Command> create(ActorRef<AlarmControlUnit.Command> controlUnit) {
        return Behaviors.setup(context -> new KeypadActor(context, controlUnit).active());
    }

    private final ActorContext<Command> context;
    private final ActorRef<AlarmControlUnit.Command> controlUnit;
    private final ActorRef<AlarmControlUnit.Response> responseAdapter;
    private final ActorRef<AlarmControlUnit.StateInfo> stateAdapter;

    private KeypadActor(
            ActorContext<Command> context,
            ActorRef<AlarmControlUnit.Command> controlUnit
    ) {
        this.context = context;
        this.controlUnit = controlUnit;
        this.responseAdapter = context.messageAdapter(
                AlarmControlUnit.Response.class,
                WrappedResponse::new
        );
        this.stateAdapter = context.messageAdapter(
                AlarmControlUnit.StateInfo.class,
                WrappedStateInfo::new
        );
    }

    private Behavior<Command> active() {
        return Behaviors.receive(Command.class)
                .onMessage(ArmFull.class, this::onArmFull)
                .onMessage(ArmPartial.class, this::onArmPartial)
                .onMessage(Disarm.class, this::onDisarm)
                .onMessage(RequestStatus.class, this::onRequestStatus)
                .onMessage(WrappedResponse.class, this::onWrappedResponse)
                .onMessage(WrappedStateInfo.class, this::onWrappedStateInfo)
                .build();
    }

    private Behavior<Command> onArmFull(ArmFull msg) {
        context.getLog().info(" Requesting FULL arming (all zones)...");
        controlUnit.tell(new AlarmControlUnit.Arm(msg.pin(), Set.of(Zone.values()), responseAdapter));
        return Behaviors.same();
    }

    private Behavior<Command> onArmPartial(ArmPartial msg) {
        context.getLog().info(" Requesting PARTIAL arming for zones {}...", msg.zones());
        controlUnit.tell(new AlarmControlUnit.Arm(msg.pin(), Set.copyOf(msg.zones()), responseAdapter));
        return Behaviors.same();
    }

    private Behavior<Command> onDisarm(Disarm msg) {
        context.getLog().info(" Sending DISARM / STOP ALARM request...");
        controlUnit.tell(new AlarmControlUnit.Disarm(msg.pin(), responseAdapter));
        return Behaviors.same();
    }

    private Behavior<Command> onRequestStatus(RequestStatus msg) {
        controlUnit.tell(new AlarmControlUnit.GetState(stateAdapter));
        return Behaviors.same();
    }

    private Behavior<Command> onWrappedResponse(WrappedResponse msg) {
        switch (msg.response()) {
            case AlarmControlUnit.CommandAccepted accepted ->
                    context.getLog().info("OK: {}", accepted.message());
            case AlarmControlUnit.InvalidPin invalidPin ->
                    context.getLog().warn("DENIED: {}", invalidPin.message());
            case AlarmControlUnit.InvalidOperation invalidOp ->
                    context.getLog().warn("INVALID OP: {}", invalidOp.message());
        }
        return Behaviors.same();
    }

    private Behavior<Command> onWrappedStateInfo(WrappedStateInfo msg) {
        AlarmControlUnit.StateInfo info = msg.stateInfo();
        context.getLog().info("Current state: {} | Active zones: {}",
                info.state(),
                info.activeZones().isEmpty() ? "NONE" : info.activeZones());
        return Behaviors.same();
    }
}