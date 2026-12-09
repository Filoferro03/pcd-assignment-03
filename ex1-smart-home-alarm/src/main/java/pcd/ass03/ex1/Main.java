package pcd.ass03.ex1;

import org.apache.pekko.actor.typed.ActorSystem;
import pcd.ass03.ex1.actors.SmartHomeSystem;
import pcd.ass03.ex1.model.Zone;

import java.time.Duration;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Scanner;
import java.util.Set;

public class Main {

    private static final String DEFAULT_PIN = "1234";
    private static final long DEFAULT_EXIT_DELAY_SEC = 10;
    private static final long DEFAULT_ENTRY_DELAY_SEC = 30;

    public static void main(String[] args) {
        String pin = args.length >= 1 ? args[0] : DEFAULT_PIN;
        long exitSec = DEFAULT_EXIT_DELAY_SEC;
        long entrySec = DEFAULT_ENTRY_DELAY_SEC;
        try {
            if (args.length >= 2) {
                exitSec = Long.parseLong(args[1]);
            }
            if (args.length >= 3) {
                entrySec = Long.parseLong(args[2]);
            }
        } catch (NumberFormatException e) {
            System.err.println("Error: exitDelaySec and entryDelaySec must be valid integers.");
            return;
        }
        if (exitSec < 0 || entrySec < 0) {
            System.err.println("Error: exitDelaySec and entryDelaySec must be non-negative.");
            return;
        }
        Duration exitDelay = Duration.ofSeconds(exitSec);
        Duration entryDelay = Duration.ofSeconds(entrySec);
        ActorSystem<SmartHomeSystem.Command> system = ActorSystem.create(
                SmartHomeSystem.create(pin, exitDelay, entryDelay),
                "smart-home-alarm-system"
        );
        printBanner(pin, exitDelay, entryDelay);
        printHelp();
        try (Scanner scanner = new Scanner(System.in)) {
            boolean running = true;
            while (running && scanner.hasNextLine()) {
                String line = scanner.nextLine().trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] tokens = line.split("\\s+");
                String cmd = tokens[0].toLowerCase();
                switch (cmd) {
                    case "arm" -> {
                        if (tokens.length < 2) {
                            System.out.println("Usage: arm <pin>");
                        } else {
                            system.tell(new SmartHomeSystem.ArmFull(tokens[1]));
                        }
                    }
                    case "arm-partial" -> {
                        if (tokens.length < 3) {
                            System.out.println("Usage: arm-partial <pin> <ZONE1,ZONE2,...>");
                            System.out.println("Available zones: " + Arrays.toString(Zone.values()));
                        } else {
                            Set<Zone> zones = parseZones(tokens[2]);
                            if (!zones.isEmpty()) {
                                system.tell(new SmartHomeSystem.ArmPartial(tokens[1], zones));
                            }
                        }
                    }
                    case "night" -> {
                        if (tokens.length < 2) {
                            System.out.println("Usage: night <pin>");
                        } else {
                            Set<Zone> nightZones = Set.of(Zone.PERIMETER, Zone.LIVING_AREA);
                            system.tell(new SmartHomeSystem.ArmPartial(tokens[1], nightZones));
                        }
                    }
                    case "disarm" -> {
                        if (tokens.length < 2) {
                            System.out.println("Usage: disarm <pin>");
                        } else {
                            system.tell(new SmartHomeSystem.Disarm(tokens[1]));
                        }
                    }
                    case "trigger" -> {
                        if (tokens.length < 2) {
                            System.out.println("Usage: trigger <sensorId>");
                        } else {
                            system.tell(new SmartHomeSystem.TriggerSensor(tokens[1]));
                        }
                    }
                    case "sensors" -> system.tell(new SmartHomeSystem.ListSensors());
                    case "status" -> system.tell(new SmartHomeSystem.RequestStatus());
                    case "help" -> printHelp();
                    case "quit", "exit" -> {
                        system.tell(new SmartHomeSystem.Shutdown());
                        running = false;
                    }
                    default -> System.out.println("Unknown command '" + cmd + "'. Type 'help' for the list of commands.");
                }
            }
        }
        system.getWhenTerminated().toCompletableFuture().join();
        System.out.println("Application terminated.");
    }

    private static Set<Zone> parseZones(String csv) {
        Set<Zone> zones = EnumSet.noneOf(Zone.class);
        for (String part : csv.split(",")) {
            String normalized = part.trim().toUpperCase();
            if (normalized.isEmpty()) {
                continue;
            }
            try {
                zones.add(Zone.valueOf(normalized));
            } catch (IllegalArgumentException e) {
                System.out.println("Unknown zone '" + part + "'. Valid zones: " + Arrays.toString(Zone.values()));
                return Set.of();
            }
        }
        return zones;
    }

    private static void printBanner(String pin, Duration exitDelay, Duration entryDelay) {
        System.out.println("  SMART HOME ALARM SYSTEM (Apache Pekko Typed)");
        System.out.println("  PIN: " + pin + " | Exit Delay: " + exitDelay.toSeconds()
                + "s | Entry Delay: " + entryDelay.toSeconds() + "s");
    }

    private static void printHelp() {
        System.out.println("""
                Commands:
                  arm <pin>                         - Full arming (all zones)
                  arm-partial <pin> <Z1,Z2,...>     - Partial arming (zones: PERIMETER, LIVING_AREA, SLEEPING_AREA)
                  night <pin>                       - Shortcut for Night Mode (PERIMETER + LIVING_AREA)
                  disarm <pin>                      - Disarm system / cancel delay / stop alarm
                  trigger <sensorId>                - Simulate a sensor event
                  sensors                           - List available sensors and their zones
                  status                            - Query current control unit state
                  help                              - Show this menu
                  quit                              - Gracefully shut down the actor system
                """);
    }
}