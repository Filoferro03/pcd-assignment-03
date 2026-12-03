package pcd.ass03.ex1.actors;

import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import org.apache.pekko.actor.typed.javadsl.TimerScheduler;
import pcd.ass03.ex1.model.SensorType;
import pcd.ass03.ex1.model.Zone;

import java.time.Duration;
import java.util.Set;

public class AlarmControlUnit {

    public sealed interface Command
            permits Arm, Disarm, SensorTriggered, GetState, ExitDelayExpired, EntryDelayExpired {}

    public record Arm(String pin, Set<Zone> zones, ActorRef<Response> replyTo) implements Command {}
    public record Disarm(String pin, ActorRef<Response> replyTo) implements Command {}
    public record SensorTriggered(String sensorId, SensorType type, Zone zone) implements Command {}
    public record GetState(ActorRef<StateInfo> replyTo) implements Command {}

    private record ExitDelayExpired() implements Command {}
    private record EntryDelayExpired(String triggerInfo) implements Command {}

    public sealed interface Response permits CommandAccepted, InvalidPin, InvalidOperation {}
    public record CommandAccepted(String message) implements Response {}
    public record InvalidPin(String message) implements Response {}
    public record InvalidOperation(String message) implements Response {}

    public enum StateName { DISARMED, EXIT_DELAY, ARMED, ENTRY_DELAY, ALARM }
    public record StateInfo(StateName state, Set<Zone> activeZones) {}

    private static final Object EXIT_TIMER_KEY = new Object();
    private static final Object ENTRY_TIMER_KEY = new Object();

    private final ActorContext<Command> context;
    private final TimerScheduler<Command> timers;
    private final String correctPin;
    private final Duration exitDelay;
    private final Duration entryDelay;
    private final ActorRef<SirenActor.Command> siren;

    private AlarmControlUnit(
            ActorContext<Command> context,
            TimerScheduler<Command> timers,
            String correctPin,
            Duration exitDelay,
            Duration entryDelay,
            ActorRef<SirenActor.Command> siren
    ) {
        this.context = context;
        this.timers = timers;
        this.correctPin = correctPin;
        this.exitDelay = exitDelay;
        this.entryDelay = entryDelay;
        this.siren = siren;
    }

    public static Behavior<Command> create(
            String correctPin,
            Duration exitDelay,
            Duration entryDelay,
            ActorRef<SirenActor.Command> siren
    ) {
        return Behaviors.withTimers(timers ->
                Behaviors.setup(context ->
                        new AlarmControlUnit(context, timers, correctPin, exitDelay, entryDelay, siren).disarmed()
                )
        );
    }

    private Behavior<Command> disarmed() {
        context.getLog().info("[CONTROL UNIT] State -> DISARMED");
        return Behaviors.receive(Command.class)
                .onMessage(Arm.class, msg -> {
                    if (!isValidPin(msg.pin())) {
                        msg.replyTo().tell(new InvalidPin("Invalid PIN. System remains DISARMED."));
                        return Behaviors.same();
                    }
                    if (msg.zones() == null || msg.zones().isEmpty()) {
                        msg.replyTo().tell(new InvalidOperation("At least one zone must be selected to arm."));
                        return Behaviors.same();
                    }
                    Set<Zone> activeZones = Set.copyOf(msg.zones());
                    timers.startSingleTimer(EXIT_TIMER_KEY, new ExitDelayExpired(), exitDelay);
                    msg.replyTo().tell(new CommandAccepted(
                            "Arming initiated for zones " + activeZones + ". Exit delay: " + exitDelay.toSeconds() + "s."
                    ));
                    return exitDelay(activeZones);
                })
                .onMessage(Disarm.class, msg -> {
                    msg.replyTo().tell(new InvalidOperation("System is already DISARMED."));
                    return Behaviors.same();
                })
                .onMessage(SensorTriggered.class, msg -> {
                    context.getLog().info("[CONTROL UNIT] (DISARMED) Sensor {} [{} - {}] ignored.",
                            msg.sensorId(), msg.type(), msg.zone());
                    return Behaviors.same();
                })
                .onMessage(GetState.class, msg -> {
                    msg.replyTo().tell(new StateInfo(StateName.DISARMED, Set.of()));
                    return Behaviors.same();
                })
                .build();
    }

    private Behavior<Command> exitDelay(Set<Zone> activeZones) {
        context.getLog().info("[CONTROL UNIT] State -> EXIT_DELAY (zones: {})", activeZones);
        return Behaviors.receive(Command.class)
                .onMessage(ExitDelayExpired.class, msg -> armed(activeZones))
                .onMessage(Disarm.class, msg -> {
                    if (!isValidPin(msg.pin())) {
                        msg.replyTo().tell(new InvalidPin("Invalid PIN. Exit delay continues."));
                        return Behaviors.same();
                    }
                    timers.cancel(EXIT_TIMER_KEY);
                    msg.replyTo().tell(new CommandAccepted("Arming cancelled. System DISARMED."));
                    return disarmed();
                })
                .onMessage(Arm.class, msg -> {
                    msg.replyTo().tell(new InvalidOperation("System is already arming (EXIT_DELAY)."));
                    return Behaviors.same();
                })
                .onMessage(SensorTriggered.class, msg -> {
                    context.getLog().info("[CONTROL UNIT] (EXIT_DELAY) Sensor {} [{} - {}] ignored.",
                            msg.sensorId(), msg.type(), msg.zone());
                    return Behaviors.same();
                })
                .onMessage(GetState.class, msg -> {
                    msg.replyTo().tell(new StateInfo(StateName.EXIT_DELAY, activeZones));
                    return Behaviors.same();
                })
                .build();
    }

    private Behavior<Command> armed(Set<Zone> activeZones) {
        context.getLog().info("[CONTROL UNIT] State -> ARMED (active zones: {})", activeZones);
        return Behaviors.receive(Command.class)
                .onMessage(SensorTriggered.class, msg -> {
                    if (!activeZones.contains(msg.zone())) {
                        context.getLog().info("[CONTROL UNIT] (ARMED) Sensor {} in INACTIVE zone {} ignored.",
                                msg.sensorId(), msg.zone());
                        return Behaviors.same();
                    }
                    String triggerInfo = msg.sensorId() + " (" + msg.type() + ", " + msg.zone() + ")";
                    context.getLog().warn("[CONTROL UNIT] Intrusion detected by {}! Starting ENTRY_DELAY ({}s).",
                            triggerInfo, entryDelay.toSeconds());
                    timers.startSingleTimer(ENTRY_TIMER_KEY, new EntryDelayExpired(triggerInfo), entryDelay);
                    return entryDelay(activeZones, triggerInfo);
                })
                .onMessage(Disarm.class, msg -> {
                    if (!isValidPin(msg.pin())) {
                        msg.replyTo().tell(new InvalidPin("Invalid PIN. System remains ARMED."));
                        return Behaviors.same();
                    }
                    msg.replyTo().tell(new CommandAccepted("System DISARMED."));
                    return disarmed();
                })
                .onMessage(Arm.class, msg -> {
                    msg.replyTo().tell(new InvalidOperation("System is already ARMED."));
                    return Behaviors.same();
                })
                .onMessage(GetState.class, msg -> {
                    msg.replyTo().tell(new StateInfo(StateName.ARMED, activeZones));
                    return Behaviors.same();
                })
                .build();
    }

    private Behavior<Command> entryDelay(Set<Zone> activeZones, String triggerInfo) {
        context.getLog().info("[CONTROL UNIT] State -> ENTRY_DELAY (triggered by: {})", triggerInfo);
        return Behaviors.receive(Command.class)
                .onMessage(EntryDelayExpired.class, msg -> {
                    siren.tell(new SirenActor.Activate("Entry delay expired after intrusion on " + msg.triggerInfo()));
                    return alarm(activeZones);
                })
                .onMessage(Disarm.class, msg -> {
                    if (!isValidPin(msg.pin())) {
                        msg.replyTo().tell(new InvalidPin("Invalid PIN! Entry delay still running."));
                        return Behaviors.same();
                    }
                    timers.cancel(ENTRY_TIMER_KEY);
                    msg.replyTo().tell(new CommandAccepted("System DISARMED in time."));
                    return disarmed();
                })
                .onMessage(SensorTriggered.class, msg -> {
                    context.getLog().info("[CONTROL UNIT] (ENTRY_DELAY) Additional sensor event {} ignored.", msg.sensorId());
                    return Behaviors.same();
                })
                .onMessage(Arm.class, msg -> {
                    msg.replyTo().tell(new InvalidOperation("Cannot arm during ENTRY_DELAY."));
                    return Behaviors.same();
                })
                .onMessage(GetState.class, msg -> {
                    msg.replyTo().tell(new StateInfo(StateName.ENTRY_DELAY, activeZones));
                    return Behaviors.same();
                })
                .build();
    }

    private Behavior<Command> alarm(Set<Zone> activeZones) {
        context.getLog().error("[CONTROL UNIT] State -> ALARM!");
        return Behaviors.receive(Command.class)
                .onMessage(Disarm.class, msg -> {
                    if (!isValidPin(msg.pin())) {
                        msg.replyTo().tell(new InvalidPin("Invalid PIN! ALARM still active."));
                        return Behaviors.same();
                    }
                    siren.tell(new SirenActor.Deactivate());
                    msg.replyTo().tell(new CommandAccepted("Alarm stopped. System DISARMED."));
                    return disarmed();
                })
                .onMessage(SensorTriggered.class, msg -> {
                    context.getLog().debug("[CONTROL UNIT] (ALARM) Sensor {} ignored (alarm already active).", msg.sensorId());
                    return Behaviors.same();
                })
                .onMessage(Arm.class, msg -> {
                    msg.replyTo().tell(new InvalidOperation("Cannot arm while in ALARM state. Disarm first."));
                    return Behaviors.same();
                })
                .onMessage(GetState.class, msg -> {
                    msg.replyTo().tell(new StateInfo(StateName.ALARM, activeZones));
                    return Behaviors.same();
                })
                .build();
    }

    private boolean isValidPin(String pin) {
        return correctPin.equals(pin);
    }
}