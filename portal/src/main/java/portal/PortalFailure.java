package portal;

// A service error that the portal can explain to the user
class PortalFailure extends RuntimeException {
    final int status;


    // Carry a friendly error message and its HTTP status together
    PortalFailure(int status, String message) {
        super(message);
        this.status = status;
    }
}
