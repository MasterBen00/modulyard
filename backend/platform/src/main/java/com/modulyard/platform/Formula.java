package com.modulyard.platform;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * A small language for amounts: numbers, names, + - * /, comparisons, and, or, not, min, max, round and if. It can only calculate: there is
 * nothing in it that reads, writes, repeats or calls anything. Yes is 1 and no is 0. All numbers are exact decimals with 34 digits.
 */
public final class Formula {

    /** A mistake in a formula, in words for the person who wrote it. */
    public static final class Wrong extends RuntimeException {
        public Wrong(String message) { super(message, null, false, false); }
    }

    public static final MathContext EXACT = MathContext.DECIMAL128;
    public static final int LONGEST = 1000;
    private static final int DEEPEST = 60;
    private static final Map<String, int[]> FUNCTIONS = Map.of("min", new int[] {2, 20}, "max", new int[] {2, 20}, "round", new int[] {1, 2}, "if", new int[] {3, 3});
    /** Words that cannot be the name of a line. */
    public static final Set<String> TAKEN = Set.of("min", "max", "round", "if", "and", "or", "not");

    private interface Part { BigDecimal value(Function<String, BigDecimal> names); }

    private record Token(char kind, String text, int at) {}

    private final String text;
    private final List<Token> tokens = new ArrayList<>();
    private final Set<String> names = new LinkedHashSet<>();
    private final Part root;
    private int next;
    private int depth;

    /** @throws Wrong when it cannot be read */
    public Formula(String text) {
        this.text = text == null ? "" : text.strip();
        if (this.text.isEmpty()) throw new Wrong("Write a formula.");
        if (this.text.length() > LONGEST) throw new Wrong("Use at most " + LONGEST + " characters.");
        split();
        root = either();
        if (peek().kind() != 'e') throw unexpected(peek());
    }

    public String text() { return text; }

    /** Every name it uses, in order. */
    public Set<String> names() { return names; }

    /** @param names gives the value of a name; it is asked only for names that are needed, as "if" skips one side */
    public BigDecimal value(Function<String, BigDecimal> names) {
        try {
            return root.value(names);
        } catch (ArithmeticException e) {
            throw new Wrong("The result is too large.");
        }
    }

    // ---- reading

    private void split() {
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            int from = i;
            if (Character.isWhitespace(c)) {
                i++;
            } else if (digit(c) || c == '.') {
                while (i < text.length() && (digit(text.charAt(i)) || text.charAt(i) == '.')) i++;
                var number = text.substring(from, i);
                if (!number.matches("\\d{1,15}(\\.\\d{1,10})?")) throw new Wrong("\"" + number + "\" at place " + (from + 1) + " is not a number. Write it like 1250.50.");
                tokens.add(new Token('n', number, from));
            } else if (letter(c)) {
                while (i < text.length() && (letter(text.charAt(i)) || digit(text.charAt(i)) || text.charAt(i) == '_')) i++;
                tokens.add(new Token('w', text.substring(from, i).toLowerCase(java.util.Locale.ROOT), from));
            } else {
                var two = i + 1 < text.length() ? text.substring(i, i + 2) : "";
                var sign = List.of("<=", ">=", "<>", "!=", "==").contains(two) ? two : String.valueOf(c);
                if (sign.length() == 1 && "+-*/(),<>=".indexOf(c) < 0) throw new Wrong("\"" + c + "\" at place " + (i + 1) + " cannot be used in a formula.");
                tokens.add(new Token('s', sign, from));
                i += sign.length();
            }
        }
        tokens.add(new Token('e', "the end", text.length()));
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }
    private static boolean letter(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'; }
    private Token peek() { return tokens.get(next); }

    private boolean take(String... texts) {
        var token = peek();
        if (token.kind() == 'e' || token.kind() == 'n' || !List.of(texts).contains(token.text())) return false;
        next++;
        return true;
    }

    private void need(String sign) { if (!take(sign)) throw new Wrong("\"" + sign + "\" is missing at place " + (peek().at() + 1) + "."); }

    private static Wrong unexpected(Token token) { return new Wrong(token.kind() == 'e' ? "The formula stops too early." : "\"" + token.text() + "\" at place " + (token.at() + 1) + " does not fit there."); }

    private Part either() {
        if (++depth > DEEPEST) throw new Wrong("There are too many brackets inside each other.");
        var left = both();
        while (take("or")) {
            var a = left;
            var b = both();
            left = n -> yes(yes(a.value(n)) || yes(b.value(n)));
        }
        depth--;
        return left;
    }

    private Part both() {
        var left = not();
        while (take("and")) {
            var a = left;
            var b = not();
            left = n -> yes(yes(a.value(n)) && yes(b.value(n)));
        }
        return left;
    }

    private Part not() {
        int times = 0;
        while (take("not")) times++;
        var part = comparison();
        boolean turned = times % 2 == 1;
        return times == 0 ? part : n -> yes(yes(part.value(n)) != turned);
    }

    private Part comparison() {
        var a = sum();
        var sign = peek().text();
        if (peek().kind() != 's' || !take("<", "<=", ">", ">=", "=", "==", "<>", "!=")) return a;
        var b = sum();
        return n -> {
            int order = a.value(n).compareTo(b.value(n));
            return yes(switch (sign) { case "<" -> order < 0; case "<=" -> order <= 0; case ">" -> order > 0; case ">=" -> order >= 0; case "=", "==" -> order == 0; default -> order != 0; });
        };
    }

    private Part sum() {
        var left = product();
        while (true) {
            var a = left;
            if (take("+")) {
                var b = product();
                left = n -> a.value(n).add(b.value(n), EXACT);
            } else if (take("-")) {
                var b = product();
                left = n -> a.value(n).subtract(b.value(n), EXACT);
            } else return left;
        }
    }

    private Part product() {
        var left = single();
        while (true) {
            var a = left;
            if (take("*")) {
                var b = single();
                left = n -> kept(a.value(n).multiply(b.value(n), EXACT));
            } else if (take("/")) {
                int from = peek().at();
                var uses = new LinkedHashSet<>(names);
                names.clear();
                var b = single();
                var what = text.substring(from, peek().at()).strip();
                // Without names in it, a zero can be found while writing.
                if (names.isEmpty() && b.value(x -> null).signum() == 0) throw new Wrong("This divides by zero: / " + what + ".");
                uses.addAll(names);
                names.clear();
                names.addAll(uses);
                left = n -> {
                    var by = b.value(n);
                    if (by.signum() == 0) throw new Wrong("This divides by zero: " + what + " is 0.");
                    return kept(a.value(n).divide(by, EXACT));
                };
            } else return left;
        }
    }

    private Part single() {
        boolean minus = false;
        while (peek().text().equals("-") || peek().text().equals("+")) minus ^= tokens.get(next++).text().equals("-");
        var part = atom();
        return minus ? n -> part.value(n).negate() : part;
    }

    private Part atom() {
        var token = peek();
        if (token.kind() == 'n') {
            next++;
            var number = new BigDecimal(token.text());
            return n -> number;
        }
        if (take("(")) {
            var inside = either();
            need(")");
            return inside;
        }
        if (token.kind() != 'w' || List.of("and", "or", "not").contains(token.text())) throw unexpected(token);
        next++;
        if (FUNCTIONS.containsKey(token.text())) return function(token);
        if (peek().text().equals("(")) throw new Wrong("There is no function called " + token.text() + ". Use min, max, round or if.");
        names.add(token.text());
        return n -> {
            var value = n.apply(token.text());
            if (value == null) throw new Wrong("There is nothing called " + token.text() + ".");
            return value;
        };
    }

    private Part function(Token name) {
        need("(");
        var parts = new ArrayList<Part>();
        do parts.add(either()); while (take(","));
        need(")");
        var amount = FUNCTIONS.get(name.text());
        if (parts.size() < amount[0] || parts.size() > amount[1]) throw new Wrong(switch (name.text()) {
            case "if" -> "Write if with three parts: if(question, when yes, when no).";
            case "round" -> "Write round(amount) or round(amount, decimals).";
            default -> "Give " + name.text() + " at least two amounts, with commas between them.";
        });
        return switch (name.text()) {
            case "min" -> n -> parts.stream().map(p -> p.value(n)).reduce(BigDecimal::min).orElseThrow();
            case "max" -> n -> parts.stream().map(p -> p.value(n)).reduce(BigDecimal::max).orElseThrow();
            case "if" -> n -> yes(parts.get(0).value(n)) ? parts.get(1).value(n) : parts.get(2).value(n);
            default -> n -> {
                var decimals = parts.size() == 1 ? BigDecimal.ZERO : parts.get(1).value(n);
                if (decimals.signum() < 0 || decimals.compareTo(BigDecimal.TEN) > 0 || decimals.stripTrailingZeros().scale() > 0) throw new Wrong("Round to between 0 and 10 decimals.");
                return parts.get(0).value(n).setScale(decimals.intValue(), RoundingMode.HALF_UP);
            };
        };
    }

    /** No amount needs 30 digits before the point, and rounding a number with a billion of them would stop the app. */
    private static BigDecimal kept(BigDecimal value) {
        if (value.signum() != 0 && (long) value.precision() - value.scale() > 30) throw new ArithmeticException();
        return value;
    }

    private static boolean yes(BigDecimal value) { return value.signum() != 0; }
    private static BigDecimal yes(boolean value) { return value ? BigDecimal.ONE : BigDecimal.ZERO; }
}
