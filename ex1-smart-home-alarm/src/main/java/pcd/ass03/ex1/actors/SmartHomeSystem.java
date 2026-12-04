package pcd.ass03.ex1.actors;

import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.PostStop;
import org.apache.pekko.actor.typed.SupervisorStrategy;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import pcd.ass03.ex1.model.SensorType;
import pcd.ass03.ex1.model.Zone;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class SmartHomeSystem {

    public sealed interface Command
            permits ArmFull, ArmPartial, Disarm, RequestStatus, TriggerSensor, ListSensors, Shutdown {}

    public record ArmFull(String pin) implements Command {}
    public record ArmPartial(String pin, Set<Zone> zones) implements Command {}
    public record Disarm(String pin) implements Command {}
    public record RequestStatus() implements Command {}
    public record TriggerSensor(String sensorId) implements Command {}
    public record ListSensors() implements Command {}
    public record Shutdown() implements Command {}

    private record SensorEntry(
            String id,
            SensorType type,
            Zone zone,
            ActorRef<SensorActor.Command> ref
    ) {}

    public static Behavior<Command> create(String pin, Duration exitDelay, Duration entryDelay) {
        return Behaviors.setup(context -> new SmartHomeSystem(context, pin, exitDelay, entryDelay).running());
    }

    private final ActorContext<Command> context;
    private final ActorRef<KeypadActor.Command> keypad;
    private final Map<String, SensorEntry> sensors;

    private SmartHomeSystem(
            ActorContext<Command> context,
            String pin,
            Duration exitDelay,
            Duration entryDelay
    ) {
        this.context = context;
        ActorRef<SirenActor.Command> siren = context.spawn(
                Behaviors.supervise(SirenActor.create())
                        .onFailure(Exception.class, SupervisorStrategy.restart()),
                "siren"
        );
        ActorRef<AlarmControlUnit.Command> controlUnit = context.spawn(
                Behaviors.supervise(AlarmControlUnit.create(pin, exitDelay, entryDelay, siren))
                        .onFailure(Exception.class, SupervisorStrategy.restart()),
                "control-unit"
        );
        this.keypad = context.spawn(
                KeypadActor.create(controlUnit),
                "keypad"
        );
        this.sensors = new LinkedHashMap<>();
        registerSensor("front-door", SensorType.DOOR_WINDOW, Zone.PERIMETER, controlUnit);
        registerSensor("back-window", SensorType.DOOR_WINDOW, Zone.PERIMETER, controlUnit);
        registerSensor("living-motion", SensorType.MOTION, Zone.LIVING_AREA, controlUnit);
        registerSensor("bedroom-motion", SensorType.MOTION, Zone.SLEEPING_AREA, controlUnit);
        context.getLog().info("Smart Home Alarm initialized (exitDelay={}s, entryDelay={}s, sensors={}).",
                exitDelay.toSeconds(), entryDelay.toSeconds(), sensors.keySet());
    }

    private void registerSensor(
            String id,
            SensorType type,
            Zone zone,
            ActorRef<AlarmControlUnit.Command> controlUnit
    ) {
        ActorRef<SensorActor.Command> ref = context.spawn(
                Behaviors.supervise(SensorActor.create(id, type, zone, controlUnit))
                        .onFailure(Exception.class, SupervisorStrategy.restart()),
                "sensor-" + id
        );
        sensors.put(id, new SensorEntry(id, type, zone, ref));
    }

    private Behavior<Command> running() {
        return Behaviors.receive(Command.class)
                .onMessage(ArmFull.class, msg -> {
                    keypad.tell(new KeypadActor.ArmFull(msg.pin()));
                    return Behaviors.same();
                })
                .onMessage(ArmPartial.class, msg -> {
                    keypad.tell(new KeypadActor.ArmPartial(msg.pin(), msg.zones()));
                    return Behaviors.same();
                })
                .onMessage(Disarm.class, msg -> {
                    keypad.tell(new KeypadActor.Disarm(msg.pin()));
                    return Behaviors.same();
                })
                .onMessage(RequestStatus.class, msg -> {
                    keypad.tell(new KeypadActor.RequestStatus());
                    return Behaviors.same();
                })
                .onMessage(TriggerSensor.class, msg -> {
                    SensorEntry entry = sensors.get(msg.sensorId());
                    if (entry == null) {
                        context.getLog().warn(" Unknown sensor '{}'. Available sensors: {}",
                                msg.sensorId(), sensors.keySet());
                    } else {
                        entry.ref().tell(new SensorActor.Trigger());
                    }
                    return Behaviors.same();
                })
                .onMessage(ListSensors.class, msg -> {
                    StringBuilder sb = new StringBuilder(" Configured sensors:");
                    sensors.values().forEach(s -> sb.append(
                            String.format("%n  - %-15s | type=%-11s | zone=%s", s.id(), s.type(), s.zone())
                    ));
                    context.getLog().info(sb.toString());
                    return Behaviors.same();
                })
                .onMessage(Shutdown.class, msg -> {
                    context.getLog().info(" Shutdown requested. Stopping all child actors...");
                    return Behaviors.stopped();
                })
                .onSignal(PostStop.class, signal -> {
                    context.getLog().info(" Smart Home Alarm stopped cleanly.");
                    return Behaviors.same();
                })
                .build();
    }
}