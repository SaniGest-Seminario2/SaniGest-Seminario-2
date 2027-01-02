package com.sanigest.customer.enums.sort;

/** Order of the list; both break ties by {@code id} so that pagination is stable. */
public enum CustomerSort {
    NAME_ASC, CREATED_AT_DESC
}
