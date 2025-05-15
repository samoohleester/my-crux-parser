package crux.ast.types;

import crux.ast.SymbolTable.Symbol;
import crux.ast.*;
import crux.ast.traversal.NullNodeVisitor;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * This class will associate types with the AST nodes from Stage 2
 */
public final class TypeChecker {
  private final ArrayList<String> errors = new ArrayList<>();

  public ArrayList<String> getErrors() {
    return errors;
  }

  public void check(DeclList ast) {
    var inferenceVisitor = new TypeInferenceVisitor();
    inferenceVisitor.visit(ast);
  }

  /**
   * Helper function, should be used to add error into the errors array
   */
  private void addTypeError(Node n, String message) {
    errors.add(String.format("TypeError%s[%s]", n.getPosition(), message));
  }

  /**
   * Helper function, should be used to record Types if the Type is an ErrorType then it will call
   * addTypeError
   */
  private void setNodeType(Node n, Type ty) {
    ((BaseNode) n).setType(ty);
    if (ty.getClass() == ErrorType.class) {
      var error = (ErrorType) ty;
      addTypeError(n, error.getMessage());
    }
  }

  /**
   * Helper to retrieve Type from the map
   */
  public Type getType(Node n) {
    return ((BaseNode) n).getType();
  }


  /**
   * This calls will visit each AST node and try to resolve it's type with the help of the
   * symbolTable.
   */
  private final class TypeInferenceVisitor extends NullNodeVisitor<Void> {
    private Symbol currentFunctionSymbol;
    private Type currentFunctionReturnType;

    private boolean hasBreak;
    private boolean lastStatementReturns;

    @Override
    public Void visit(VarAccess vaccess) {
      Symbol symbol = vaccess.getSymbol();
      Type type = symbol.getType();
      setNodeType(vaccess, type);
      return null;
    }

    @Override
    public Void visit(ArrayDecl arrayDecl) {
      return null;
    }

    @Override
    public Void visit(Assignment assignment) {
      Type loc = inferType(assignment.getLocation());
      Type val = inferType(assignment.getValue());
      loc.assign(val);
      return null;
    }

    @Override
    public Void visit(Break brk) {
      return null;
    }

    @Override
    public Void visit(FuncCall funcCall) {
      // Visits all argument expressions and implicitly sets types
      for (Expression arg : funcCall.getArguments()){
        arg.accept(this);
      }

      Symbol callee = funcCall.getCallee();

      // Cannot declare as FuncType since .getType() returns base type
      Type calleeType = callee.getType();

      // Ensures type is FuncType
      if (!(calleeType instanceof FuncType)){
        setNodeType(funcCall, new ErrorType("Callee is not a function: " + callee.getName()));
        return null;
      }

      FuncType funcType = (FuncType) calleeType;
      TypeList actualArgTypes = new TypeList();

      for (Expression arg : funcCall.getArguments()){
        actualArgTypes.append(getType(arg));
      }

      Type result = funcType.call(actualArgTypes);
      setNodeType(funcCall, result);
      return null;

    }

    @Override
    public Void visit(Continue cont) {
      return null;
    }

    @Override
    public Void visit(DeclList declList) {
      for (Node n : declList.getChildren()){
        n.accept(this);
      }
      return null;
    }

    @Override
    public Void visit(FuncDef funcDef) {
      currentFunctionSymbol = funcDef.getSymbol();
      Type funcType = currentFunctionSymbol.getType();
      if (!(funcType instanceof FuncType)){
        setNodeType(funcDef, new ErrorType("Declared type of function is not FuncType."));
        return null;
      }
      FuncType ft = (FuncType) funcType;
      currentFunctionReturnType = ft.getRet();
      funcDef.getStatements().accept(this);
      setNodeType(funcDef, ft);
      return null;
    }

    @Override
    public Void visit(IfElseBranch ifElseBranch) {
      return null;
    }

    @Override
    public Void visit(ArrayAccess access) {
      return null;
    }

    @Override
    public Void visit(LiteralBool literalBool) {
      setNodeType(literalBool, new BoolType());
      return null;
    }

    @Override
    public Void visit(LiteralInt literalInt) {
      setNodeType(literalInt, new IntType());
      return null;
    }

    @Override
    public Void visit(Loop loop) {
      return null;
    }

    @Override
    public Void visit(OpExpr op) {
      op.getLeft().accept(this);
      if (op.getOp() != OpExpr.Operation.LOGIC_NOT){
        op.getRight().accept(this);
      }

      Type left = getType(op.getLeft());
      Type right = (op.getOp() != OpExpr.Operation.LOGIC_NOT)
              ? getType(op.getRight())
              : null;

      Type resultType;

      switch (op.getOp()){
        case GT:
        case GE:
        case LT:
        case LE:
        case EQ:
          resultType = left.compare(right);
          break;
        case ADD:
          resultType = left.add(right);
          break;
        case SUB:
          resultType = left.sub(right);
          break;
        case MULT:
          resultType = left.mul(right);
          break;
        case DIV:
          resultType = left.div(right);
          break;
        case LOGIC_AND:
          resultType = left.and(right);
          break;
        case LOGIC_OR:
          resultType = left.or(right);
          break;
        case LOGIC_NOT:
          resultType = left.not();
          break;
        default:
          resultType = new ErrorType("Unknown Operator...");
      }
      setNodeType(op, resultType);
      return null;
    }

    @Override
    public Void visit(Return ret) {
      return null;
    }

    @Override
    public Void visit(StatementList statementList) {
      for (Node n : (statementList.getChildren())){
        n.accept(this);
      }
      return null;
    }

    @Override
    public Void visit(VarDecl varDecl) {
      Symbol symbol = varDecl.getSymbol();
      Type declaredType = symbol.getType();
      setNodeType(varDecl, declaredType);
      return null;
    }

    private Type inferType(Node node) {
      node.accept(this);
      return ((BaseNode) node).getType();
    }
  }
}
