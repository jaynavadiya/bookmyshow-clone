# 02: Lambdas & functional interfaces

**Code:** `services/api-gateway/src/main/java/com/joyn/bms/gateway/ratelimit/RateLimitConfig.java`

## TL;DR
- A **functional interface** is an interface with **exactly one abstract method**. It describes
  "a piece of behaviour" (one job).
- A **lambda** is a short way to write an object that implements that one method, without writing a class.
- `exchange -> { ... }` in `RateLimitConfig` **is** a `KeyResolver` object. The lambda body becomes
  the body of `KeyResolver.resolve(...)`.

---

## 1. The problem lambdas solve: passing *behaviour* around

Normally you pass **data** to methods: `book(seatId)`. Sometimes you want to pass **what to do**:
- "Sort these, and here is *how to compare* two items."
- "Rate-limit requests, and here is *how to decide whose bucket* a request belongs to."

Java only passes values and objects, never bare functions. So behaviour has to be wrapped in an object
that implements an interface. Before Java 8 that meant a lot of ceremony; lambdas removed it.

## 2. Generic example: a ticket discount (step by step)

### Step 1: define the "shape" of the behaviour
```java
@FunctionalInterface              // optional: the compiler errors if you add a 2nd abstract method
interface Discount {
    double apply(double price);   // ONE abstract method → functional interface
}
```

### Step 2: the old way, writing a whole class
```java
class StudentDiscount implements Discount {
    @Override
    public double apply(double price) {
        return price * 0.8;
    }
}

Discount d = new StudentDiscount();
d.apply(1000);   // 800.0
```
That's 6 lines of boilerplate for one line of logic.

### Step 3: anonymous class (Java 1.1+): no named class, still noisy
```java
Discount d = new Discount() {
    @Override
    public double apply(double price) {
        return price * 0.8;
    }
};
```

### Step 4: lambda (Java 8+)
```java
Discount d = price -> price * 0.8;
d.apply(1000);   // 800.0
```
How the compiler reads it:
1. The target type is `Discount`. It has one abstract method, `apply(double)`, which returns `double`.
2. So `price` must be that `double` parameter, and `price * 0.8` is the return value.
3. It builds an object implementing `Discount` whose `apply` runs that expression.

The lambda has **no meaning without a target type**. `var d = price -> price * 0.8;` does not
compile, because the compiler can't tell which interface you mean.

### Step 5: why it's useful, passing behaviour to a method
```java
double checkout(double price, Discount discount) {
    return discount.apply(price);
}

checkout(1000, p -> p * 0.8);        // student: 800
checkout(1000, p -> p - 150);        // coupon:  850
checkout(1000, p -> p);              // none:   1000
checkout(1000, p -> Math.max(0, p * 0.5 - 100));   // anything you like
```
`checkout` doesn't know or care which discount it gets. That's the **Strategy pattern**
in one line.

## 3. The repo example: `KeyResolver`

Spring Cloud Gateway defines (simplified):
```java
@FunctionalInterface
public interface KeyResolver {
    Mono<String> resolve(ServerWebExchange exchange);   // the one abstract method
}
```
The rate limiter filter needs a key per request, but it can't know how *your* app identifies
users. So it asks you for that behaviour, the same way `checkout` asks for a `Discount`.

Our code:
```java
@Bean
KeyResolver userKeyResolver() {
    return exchange -> {                                          // ← parameter of resolve(...)
        String user = exchange.getRequest().getHeaders().getFirst("X-User-Id");
        if (user != null && !user.isBlank()) {
            return Mono.just("user:" + user);                     // ← return value of resolve(...)
        }
        var address = exchange.getRequest().getRemoteAddress();
        return Mono.just("ip:" + (address == null ? "unknown" : address.getAddress().getHostAddress()));
    };
}
```
- The method returns `KeyResolver`, so that is the **target type**.
- `exchange` is the `ServerWebExchange` parameter. Its type is inferred, so you don't write it.
- The `{ ... }` block is the body of `resolve`, and its `return`s must produce `Mono<String>`.

**It is exactly equivalent to this class**, which you could write instead:
```java
class UserKeyResolver implements KeyResolver {
    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        String user = exchange.getRequest().getHeaders().getFirst("X-User-Id");
        if (user != null && !user.isBlank()) {
            return Mono.just("user:" + user);
        }
        var address = exchange.getRequest().getRemoteAddress();
        return Mono.just("ip:" + (address == null ? "unknown" : address.getAddress().getHostAddress()));
    }
}

@Bean
KeyResolver userKeyResolver() { return new UserKeyResolver(); }
```
At runtime the gateway calls `userKeyResolver.resolve(exchange)` once per request, and our lambda body
runs.

**Lambdas inside the lambda.** The reactive example in note 01, `.map(tier -> tier + ":" + user)`, is also a
lambda. `Mono.map` takes a `java.util.function.Function<T, R>`, which is a functional interface whose one
method is `R apply(T t)`.

## 4. Lambda syntax cheat sheet
```java
() -> 42                                 // no parameters
x -> x * 2                               // one parameter: parentheses optional
(x, y) -> x + y                          // two parameters
(int x, int y) -> x + y                  // explicit types (rarely needed)
x -> {                                   // block body: needs braces + return
    int doubled = x * 2;
    return doubled + 1;
}
```
Expression body (no braces) returns automatically. Block body (with braces) needs an explicit `return`,
unless the method returns `void`.

## 5. Method references: an even shorter lambda
When a lambda only calls an existing method, you can name the method instead:

| Lambda | Method reference | Kind |
|---|---|---|
| `s -> s.toUpperCase()` | `String::toUpperCase` | instance method of the parameter |
| `s -> System.out.println(s)` | `System.out::println` | method on a specific object |
| `s -> Integer.parseInt(s)` | `Integer::parseInt` | static method |
| `() -> new ArrayList<>()` | `ArrayList::new` | constructor |

## 6. Built-in functional interfaces (`java.util.function`)
You rarely need to define your own; the JDK has the common shapes:

| Interface | Method | Shape | Example |
|---|---|---|---|
| `Function<T,R>` | `R apply(T)` | transform | `seat -> seat.price()` |
| `Predicate<T>` | `boolean test(T)` | yes/no check | `seat -> seat.isAvailable()` |
| `Supplier<T>` | `T get()` | produce a value | `() -> UUID.randomUUID()` |
| `Consumer<T>` | `void accept(T)` | do something, return nothing | `id -> log.info("held {}", id)` |
| `BiFunction<T,U,R>` | `R apply(T,U)` | two inputs | `(a, b) -> a + b` |
| `UnaryOperator<T>` | `T apply(T)` | same type in and out | `p -> p * 0.8` |

Older JDK interfaces are also functional: `Runnable` (`void run()`), `Callable<V>` (`V call()`),
`Comparator<T>` (`int compare(T,T)`).

So the `Discount` example could just be `UnaryOperator<Double> student = p -> p * 0.8;`, or better
`DoubleUnaryOperator`, to avoid boxing `double` into `Double`. A named interface like `Discount` or
`KeyResolver` is still worth having when the name explains the intent.

## 7. Where you'll see lambdas everywhere: streams
```java
List<String> names = List.of("Asha", "Rohan", "Zoe", "Bilal");

List<String> result = names.stream()
        .filter(n -> n.length() > 3)            // Predicate<String>
        .map(String::toUpperCase)               // Function<String,String>
        .sorted(Comparator.reverseOrder())      // Comparator<String>
        .toList();
// [ROHAN, BILAL, ASHA]
```
Each step takes a functional interface; you pass behaviour, and the stream decides when to run it.

## 8. Rules and gotchas (common interview material)
1. **"Exactly one abstract method."** `default` and `static` methods don't count, and neither do methods
   inherited from `Object` such as `equals`. `Comparator` has many default methods (`reversed()`,
   `thenComparing()`) and is still functional.
2. **Captured variables must be *effectively final*:**
   ```java
   double rate = 0.8;
   Discount d = p -> p * rate;   // OK: rate is never reassigned
   rate = 0.7;                   // ✗ compile error: now rate isn't effectively final
   ```
   Why: the lambda may run later, or on another thread. Java copies the *value*, so allowing reassignment
   would make the copy and the variable silently disagree. Mutating the *object* a variable points to
   (e.g. `list.add(..)`) compiles, but it's a thread-safety risk.
3. **`this` inside a lambda** means the enclosing class instance. In an anonymous class, `this` is the
   anonymous object itself.
4. **No checked exceptions** unless the interface method declares them. `Function.apply` doesn't declare
   any, so a lambda calling a method that throws `IOException` must catch it.
5. **Lambdas aren't anonymous classes under the hood.** The compiler uses `invokedynamic`, so no extra
   `.class` file is generated per lambda. That's a nice detail to mention, not essential.

## Interview questions
1. What is a functional interface? Is `Comparator` one, given it has many methods?
2. What does `@FunctionalInterface` do? Is it required? *(no; it's a compile-time check)*
3. Why must captured local variables be effectively final?
4. Lambda vs anonymous class: differences? *(`this`, can hold state, multiple methods, bytecode)*
5. `Function` vs `Consumer` vs `Supplier` vs `Predicate`?
6. What is a method reference? Name its four kinds.
7. How does a lambda implement the Strategy pattern? Give an example from your project. *(KeyResolver)*
