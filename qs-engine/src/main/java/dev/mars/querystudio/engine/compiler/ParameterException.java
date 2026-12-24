package dev.mars.querystudio.engine.compiler;

/** A named parameter is written wrongly, or has no value or a value of the wrong type. */
public final class ParameterException extends RuntimeException {

    private final String parameter;

    public ParameterException(String message) {
        this(null, message);
    }

    public ParameterException(String parameter, String message) {
        super(message);
        this.parameter = parameter;
    }

    public String parameter() { return parameter; }
}
