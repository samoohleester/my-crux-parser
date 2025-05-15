package crux.ast.types;

/**
 * The field args is a TypeList with a type for each param. The type ret is the type of the function
 * return. The function return could be int, bool, or void. This class should implement the call
 * method.
 */
public final class FuncType extends Type implements java.io.Serializable {
  static final long serialVersionUID = 12022L;

  private TypeList args;
  private Type ret;

  public FuncType(TypeList args, Type returnType) {
    this.args = args;
    this.ret = returnType;
  }

  public Type getRet() {
    return ret;
  }

  public TypeList getArgs() {
    return args;
  }

  @Override
  public boolean equivalent(Type that) {
    if (that == null)
      return false;
    if (!(that instanceof FuncType))
      return false;

    FuncType aType = (FuncType) that;
    return this.ret.equivalent(aType.ret) && this.args.equivalent(aType.args);
  }

  @Override
  Type call(Type args) {
    if (!(args instanceof TypeList)){
      return new ErrorType("Expected arguments: " + args);
    }
    TypeList actualArgs = (TypeList) args;

    if (this.args.equivalent(args)) {
      return this.ret;
    }
    return super.call(args);
  }

  @Override
  public String toString() {
    return "func(" + args + "):" + ret;
  }
}
