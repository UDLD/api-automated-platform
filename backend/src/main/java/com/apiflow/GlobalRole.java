package com.apiflow;

public enum GlobalRole {
  VIEWER,
  EDITOR,
  PROJECT_ADMIN,
  ADMIN;

  public boolean edits() {
    return ordinal() >= EDITOR.ordinal();
  }

  public boolean managesProjects() {
    return ordinal() >= PROJECT_ADMIN.ordinal();
  }

  public static GlobalRole parse(Object value) {
    try {
      return valueOf(Json.str(value));
    } catch (Exception e) {
      throw new IllegalArgumentException(
        "角色必须为 VIEWER、EDITOR、PROJECT_ADMIN 或 ADMIN"
      );
    }
  }
}
