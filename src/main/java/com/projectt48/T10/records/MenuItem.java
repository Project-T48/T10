package com.projectt48.T10.records;

import com.projectt48.T10.enums.GroupColor;
import com.projectt48.T10.enums.GroupType;
import jakarta.annotation.Nullable;

public record MenuItem (GroupType groupName, GroupColor groupColorHex, String username,boolean active, Runnable mainAction, @Nullable Runnable subAction){
}
