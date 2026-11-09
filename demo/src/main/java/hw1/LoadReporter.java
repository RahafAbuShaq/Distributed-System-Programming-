package hw1;

// Publishes how many clients a manager is serving now, so a local application
// can tell whether this manager is "available" (fewer than manager-clients-n clients).
// Real version: Ec2LoadReporter (EC2 tag ActiveClients). Tests: a fake that records the numbers.
public interface LoadReporter {

    void reportActiveClients(int count);

    // For tests and local runs that do not care about the load.
    LoadReporter NONE = count -> { };
}